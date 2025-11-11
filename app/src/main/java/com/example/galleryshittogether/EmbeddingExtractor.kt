package com.example.galleryshittogether

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import android.util.Log
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.room.*
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.sqrt

//            val folders by viewModel.folders.collectAsState()
//val userFolders by viewModel.folders.collectAsState()
////            val foldersToShow = systemFolders + userFolders
//val foldersToShow = userFolders

// ----------------------------- Room: Entity/Converter/Dao/Database -----------------------------

@Entity(tableName = "embeddings")
data class EmbeddingEntity(
    @PrimaryKey val uri: String,
    val embedding: ByteArray
)

object EmbeddingConverter {
    @TypeConverter
    @JvmStatic
    fun floatArrayToByteArray(array: FloatArray?): ByteArray? {
        if (array == null) return null
        val bb = ByteBuffer.allocate(array.size * 4).order(ByteOrder.nativeOrder())
        for (f in array) bb.putFloat(f)
        return bb.array()
    }

    @TypeConverter
    @JvmStatic
    fun byteArrayToFloatArray(bytes: ByteArray?): FloatArray? {
        if (bytes == null) return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder())
        val out = FloatArray(bytes.size / 4)
        var idx = 0
        while (bb.remaining() >= 4) {
            out[idx++] = bb.getFloat()
        }
        return out
    }
}

@Dao
interface EmbeddingDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: EmbeddingEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<EmbeddingEntity>)

    @Query("SELECT * FROM embeddings")
    suspend fun getAll(): List<EmbeddingEntity>

    @Query("SELECT * FROM embeddings WHERE uri = :uri LIMIT 1")
    suspend fun getByUri(uri: String): EmbeddingEntity?

    @Query("DELETE FROM embeddings WHERE uri = :uri")
    suspend fun deleteByUri(uri: String)

    @Query("DELETE FROM embeddings")
    suspend fun clearAll()
}

@Database(entities = [EmbeddingEntity::class], version = 1, exportSchema = false)
@TypeConverters(EmbeddingConverter::class)
abstract class EmbeddingDatabase : RoomDatabase() {
    abstract fun embeddingDao(): EmbeddingDao

    companion object {
        @Volatile
        private var INSTANCE: EmbeddingDatabase? = null

        fun getInstance(context: Context): EmbeddingDatabase {
            return INSTANCE ?: synchronized(this) {
                val inst = Room.databaseBuilder(
                    context.applicationContext,
                    EmbeddingDatabase::class.java,
                    "embedding_db"
                )
                    .fallbackToDestructiveMigration(false)
                    .build()
                INSTANCE = inst
                inst
            }
        }
    }
}

// ----------------------------- Data model used elsewhere -----------------------------

data class ImageEmbedding(
    val uri: String,
    val embedding: FloatArray
)

// ----------------------------- EmbeddingExtractor (TFLite helper) -----------------------------

/**
 * EmbeddingExtractor:
 * - Автоопределяет input/output форму
 * - Переиспользует входной ByteBuffer
 * - Поддерживает FLOAT32 и quantized uint8
 * - thread-safe (synchronized run)
 */
class EmbeddingExtractor(
    context: Context,
    modelAssetName: String = "model.tflite",
    numThreads: Int = 2,
    private val inputMean: Float = 0f,
    private val inputStd: Float = 1f
) : Closeable {

    private val interpreter: Interpreter

    // входные параметры модели (инициализируются в init)
    private val inputShape: IntArray
    private val inputDataType: DataType
    private val inputByteSize: Int
    private val reusableInputBuffer: ByteBuffer

    // выход
    private val outputTensorShape: IntArray
    private val outputDataType: DataType
    private val outputSize: Int
    private val reusableOutputContainer: Any


    init {
        val model = loadModelFile(context, modelAssetName)
        val opts = Interpreter.Options().apply { setNumThreads(numThreads) }
        interpreter = Interpreter(model, opts)

        // input tensor info
        val inputTensor = interpreter.getInputTensor(0)
        inputShape = inputTensor.shape() // e.g. [1, h, w, c]
        inputDataType = inputTensor.dataType()

        // вычисляем width/height/channels (предполагается NHWC)
        val channels = when {
            inputShape.size >= 4 -> inputShape[3]
            inputShape.size == 3 -> inputShape[2]
            else -> 3
        }
        val height = if (inputShape.size >= 2) inputShape[1] else 224
        val width = if (inputShape.size >= 3) inputShape[2] else 224

        val bytesPerChannel = if (inputDataType == DataType.FLOAT32) 4 else 1
        inputByteSize = width * height * channels * bytesPerChannel
        reusableInputBuffer = ByteBuffer.allocateDirect(inputByteSize).order(ByteOrder.nativeOrder())

        // output tensor info
        val outTensor = interpreter.getOutputTensor(0)
        outputTensorShape = outTensor.shape() // e.g. [1,512,1,1]
        outputDataType = outTensor.dataType()
        outputSize = outputTensorShape.reduce { acc, v -> acc * v }

        // создаём reuse-контейнер для вывода (соответствует форме outTensor)
        reusableOutputContainer = createOutputContainer(outputTensorShape)

//        Log.d("EmbeddingExtractor", "Model input shape: ${inputShape.contentToString()}, dtype=$inputDataType")
//        Log.d("EmbeddingExtractor", "Model output shape: ${outputTensorShape.contentToString()}, dtype=$outputDataType, outputSize=$outputSize")
    }

    override fun close() {
        try { interpreter.close() } catch (_: Exception) {}
    }

    fun extractEmbedding(bitmap: Bitmap): FloatArray {
        // приводим bitmap к ожиданиям модели (NHWC width/height)
        val targetWidth = if (inputShape.size >= 3) inputShape[2] else 224
        val targetHeight = if (inputShape.size >= 2) inputShape[1] else 224

        val bmpForModel = if (bitmap.width == targetWidth && bitmap.height == targetHeight) {
            bitmap
        } else {
            // создаём масштабированную копию
            Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true)
        }

        prepareInputBuffer(bmpForModel, reusableInputBuffer)
        val result = extractEmbedding(reusableInputBuffer)

        // если мы создали временную копию — освободим её
        if (bmpForModel !== bitmap) {
            try { bmpForModel.recycle() } catch (_: Exception) {}
        }
        return result
    }

//    Error processing
// ------------------------------------------------------------
    // Заменяем функцию extractEmbedding(inputBuffer)
    fun extractEmbedding(inputBuffer: ByteBuffer): FloatArray {
        synchronized(this) {
            inputBuffer.rewind()

            try {
                interpreter.run(inputBuffer, reusableOutputContainer)
            } catch (e: IllegalArgumentException) {
                Log.e("hui", "Interpreter.run failed: ${e.message}. Out shape: ${outputTensorShape.contentToString()}", e)
                throw e
            } catch (t: Throwable) {
                Log.e("hui", "Interpreter.run throwable: ${t.message}", t)
                throw t
            }

            return flattenOutput(reusableOutputContainer)
        }
    }

    private fun prepareInputBuffer(bitmap: Bitmap, buffer: ByteBuffer) {
        buffer.rewind()
        buffer.clear()

        val width = bitmap.width
        val height = bitmap.height
        val intValues = IntArray(width * height)
        bitmap.getPixels(intValues, 0, width, 0, 0, width, height)

        if (inputDataType == DataType.FLOAT32) {
            for (pixel in intValues) {
                val r = ((pixel shr 16) and 0xFF) / 255.0f
                val g = ((pixel shr 8) and 0xFF) / 255.0f
                val b = (pixel and 0xFF) / 255.0f
                buffer.putFloat((r - inputMean) / inputStd)
                buffer.putFloat((g - inputMean) / inputStd)
                buffer.putFloat((b - inputMean) / inputStd)
            }
        } else {
            for (pixel in intValues) {
                val r = ((pixel shr 16) and 0xFF)
                val g = ((pixel shr 8) and 0xFF)
                val b = (pixel and 0xFF)
                buffer.put(r.toByte())
                buffer.put(g.toByte())
                buffer.put(b.toByte())
            }
        }
        buffer.rewind()
    }

    private fun loadModelFile(context: Context, modelName: String): MappedByteBuffer {
        val afd = context.assets.openFd(modelName)
        FileInputStream(afd.fileDescriptor).use { inputStream ->
            val fc = inputStream.channel
            return fc.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.declaredLength)
        }
    }


    // -----------------------------
// createOutputContainer: поддержка rank 1..4
    private fun createOutputContainer(shape: IntArray): Any {
        return when (shape.size) {
            1 -> FloatArray(shape[0])
            2 -> Array(shape[0]) { FloatArray(shape[1]) }
            3 -> Array(shape[0]) { Array(shape[1]) { FloatArray(shape[2]) } }
            4 -> Array(shape[0]) { Array(shape[1]) { Array(shape[2]) { FloatArray(shape[3]) } } }
            else -> throw IllegalArgumentException("Unsupported output rank: ${shape.size}")
        }
    }

    // -----------------------------
// flattenOutput: распаковка в FloatArray
    private fun flattenOutput(output: Any): FloatArray {
        return when (output) {
            is FloatArray -> output
            is Array<*> -> {
                // rank 2: Array<FloatArray>
                if (output.isNotEmpty() && output[0] is FloatArray) {
                    val a = output as Array<FloatArray>
                    val total = a.sumOf { it.size }
                    val res = FloatArray(total)
                    var idx = 0
                    for (i in a) for (v in i) res[idx++] = v
                    res
                }
                // rank 3: Array<Array<FloatArray>>
                else if (output.isNotEmpty() && output[0] is Array<*> && (output[0] as Array<*>)[0] is FloatArray) {
                    val a = output as Array<Array<FloatArray>>
                    val total = a.sumOf { outer -> outer.sumOf { it.size } }
                    val res = FloatArray(total)
                    var idx = 0
                    for (i in a) for (j in i) for (v in j) res[idx++] = v
                    res
                }
                // rank 4: Array<Array<Array<FloatArray>>>
                else if (output.isNotEmpty() && output[0] is Array<*> &&
                    (output[0] as Array<*>)[0] is Array<*> &&
                    ((output[0] as Array<*>)[0] as Array<*>)[0] is FloatArray) {
                    val a = output as Array<Array<Array<FloatArray>>>
                    val total = a.sumOf { a1 -> a1.sumOf { a2 -> a2.sumOf { it.size } } }
                    val res = FloatArray(total)
                    var idx = 0
                    for (i in a) for (j in i) for (k in j) for (v in k) res[idx++] = v
                    res
                } else {
                    throw IllegalArgumentException("Unsupported output container type: ${output::class}")
                }
            }
            else -> throw IllegalArgumentException("Unsupported output container type: ${output::class}")
        }
    }
}

// ----------------------------- Provider: singleton access -----------------------------

/**
 * EmbeddingProvider — ленивый синглтон для одного экземпляра EmbeddingExtractor
 * Инициализируй один раз в Application.onCreate() или при старте Activity:
 * EmbeddingProvider.init(appContext)
 */
object EmbeddingProvider {
    @Volatile
    private var instance: EmbeddingExtractor? = null

    fun init(context: Context, modelName: String = "model.tflite", numThreads: Int = 2) {
        if (instance == null) {
            synchronized(this) {
                if (instance == null) {
                    instance = EmbeddingExtractor(context.applicationContext, modelName, numThreads)
                }
            }
        }
    }

    fun get(): EmbeddingExtractor {
        return instance ?: throw IllegalStateException("EmbeddingProvider not initialized. Call EmbeddingProvider.init(context) first.")
    }

    fun close() {
        synchronized(this) {
            try { instance?.close() } catch (_: Exception) {}
            instance = null
        }
    }
}

// ----------------------------- Repository: save/load/find/migrate/buildIndex -----------------------------

/**
 * EmbeddingRepository — единая точка работы с эмбеддингами:
 * - хранение/чтение (Room)
 * - апсерт / удаление
 * - поиск похожих (косинус)
 * - buildIndex (из списка uri)
 * - миграция из старого embeddings.json (если есть)
 */
class EmbeddingRepository(
    private val db: EmbeddingDatabase,
    private val extractorProvider: () -> EmbeddingExtractor
) {
    private val dao = db.embeddingDao()
    private val gson = Gson()

    // --- CRUD ---
    suspend fun upsert(uri: String, embedding: FloatArray) {
        dao.upsert(EmbeddingEntity(uri, floatArrayToBytes(embedding)))
    }

    suspend fun upsertAll(list: List<ImageEmbedding>) {
        val entities = list.map { EmbeddingEntity(it.uri, floatArrayToBytes(it.embedding)) }
        dao.upsertAll(entities)
    }

    suspend fun getAll(): List<ImageEmbedding> {
        return dao.getAll().map { ImageEmbedding(it.uri, byteArrayToFloatArray(it.embedding)) }
    }
    // robust get: попробуем несколько вариантов ключа
    suspend fun getByUriRobust(uriStr: String): ImageEmbedding? {
        // 1) прямой
        dao.getByUri(uriStr)?.let { return ImageEmbedding(it.uri, byteArrayToFloatArray(it.embedding)) }

        // 2) нормализованный вариант (используем существующую normalizeUri)
        val normalized = normalizeUri(Uri.parse(uriStr))
        if (normalized != uriStr) {
            dao.getByUri(normalized)?.let { return ImageEmbedding(it.uri, byteArrayToFloatArray(it.embedding)) }
        }

        // 3) если uri выглядит как DocumentsContract (image%3A<ID>), попробуем собрать media URI
        try {
            val lower = uriStr.lowercase()
            if (lower.contains("image%3a") || lower.contains("image:")) {
                // извлечём id
                val id = Uri.parse(uriStr).lastPathSegment
                    ?.substringAfter("image%3A")
                    ?.substringAfter("image:")
                if (!id.isNullOrBlank()) {
                    val mediaUri = "content://media/external/images/media/$id"
                    dao.getByUri(mediaUri)?.let { return ImageEmbedding(it.uri, byteArrayToFloatArray(it.embedding)) }
                }
            }
        } catch (e: Exception) {
            // ничего — просто не возвращаем
        }

        // 4) пробуем ещё один normalize на Uri.parse(uriStr).toString()
        runCatching {
            val reparsed = Uri.parse(uriStr).toString()
            if (reparsed != uriStr) {
                dao.getByUri(reparsed)?.let { return ImageEmbedding(it.uri, byteArrayToFloatArray(it.embedding)) }
            }
        }

        // не нашли
        return null
    }

    /**
     * Убедиться, что для конкретного URI есть эмбеддинг в БД.
     * Если нет — попытается вычислить его (вызовет buildIndexFromUris для единичного URI).
     * Возвращает true если эмбеддинг существует или был успешно создан.
     */
    suspend fun ensureEmbeddingForUri(context: Context, uri: Uri, targetWidth: Int = 224, targetHeight: Int = 224): Boolean {
        // быстрый check
        val existing = getByUriRobust(uri.toString())
        if (existing != null) return true

        // Попытаемся построить эмбеддинг прямо сейчас для этого URI (будет записан в БД)
        return try {
            // buildIndexFromUris ожидает List<Uri>, безопасно для одиночного вызова
            buildIndexFromUris(context, listOf(uri), targetWidth = targetWidth, targetHeight = targetHeight, onProgress = null)
            // проверим снова
            getByUriRobust(uri.toString()) != null
        } catch (e: Exception) {
            Log.e("EmbeddingRepository", "ensureEmbeddingForUri failed for $uri : ${e.message}", e)
            false
        }
    }

//    suspend fun getByUri(uri: String): ImageEmbedding? {
//        return dao.getByUri(uri)?.let { ImageEmbedding(it.uri, byteArrayToFloatArray(it.embedding)) }
//    }
suspend fun getByUri(uri: String): ImageEmbedding? {
    // Шаг 1. Смотрим, что пришло
    val existing = getByUriRobust(uri.toString())
    Log.e("hui", "existing: $existing")



    Log.e("hui", "Запрос uri: $uri")

    // Шаг 2. Запрашиваем из DAO
    val entity = dao.getByUri(uri)
    Log.e("hui", "Результат из DAO: $entity")

    // Шаг 3. Проверяем, есть ли embedding
    if (entity == null) {
        Log.e("hui", "Элемент не найден в базе")
        return null
    }

    // Шаг 4. Преобразуем embedding
    val floatArray = try {
        byteArrayToFloatArray(entity.embedding)
    } catch (e: Exception) {
        Log.e("hui", "Ошибка при преобразовании embedding", e)
        return null
    }
    Log.e("hui", "floatArray длина: ${floatArray.size}")

    // Шаг 5. Собираем финальный объект
    val imageEmbedding = ImageEmbedding(entity.uri, floatArray)
    Log.e("hui", "Создан ImageEmbedding: $imageEmbedding")

    return imageEmbedding
}

    suspend fun deleteByUri(uri: String) {
        dao.deleteByUri(uri)
    }

    suspend fun clearAll() {
        dao.clearAll()
    }

    // --- build index: из готовых Bitmap'ов ---
    /**
     * Принимает map uri->bitmap (bitmap уже подогнан под размер модели) и сохраняет эмбеддинги.
     * onProgress(processed, total)
     */
    suspend fun buildIndexFromBitmaps(
        map: Map<String, Bitmap>,
        onProgress: ((Int, Int) -> Unit)? = null
    ) = withContext(Dispatchers.IO) {
        val extractor = extractorProvider()
        val total = map.size
        var processed = 0
        val entities = mutableListOf<EmbeddingEntity>()
        for ((uri, bmp) in map) {
            try {
                val emb = extractor.extractEmbedding(bmp)
                entities.add(EmbeddingEntity(uri, floatArrayToBytes(emb)))
            } catch (e: Exception) {
                Log.e("hui", "Error extracting for $uri: ${e.message}", e)
            }
            processed++
            if (processed % 50 == 0) {
                dao.upsertAll(entities.toList())
                entities.clear()
            }
            onProgress?.invoke(processed, total)
        }
        if (entities.isNotEmpty()) dao.upsertAll(entities)
    }

    // --- build index from URIs (loads bitmaps itself, safe for large galleries) ---
    suspend fun buildIndexFromUris(
        context: Context,
        uris: List<Uri>,
        targetWidth: Int = 224,
        targetHeight: Int = 224,
        onProgress: ((Int, Int) -> Unit)? = null
    ) = withContext(Dispatchers.IO) {
        val extractor = extractorProvider()
        val total = uris.size
        var processed = 0
        val entities = mutableListOf<EmbeddingEntity>()
        for (uri in uris) {
            try {
                val bmp = loadScaledBitmapFromUri(context, uri, targetWidth, targetHeight)
                if (bmp != null) {
                    val emb = extractor.extractEmbedding(bmp)
                    entities.add(EmbeddingEntity(uri.toString(), floatArrayToBytes(emb)))
                    bmp.recycle()
                }

            } catch (e: Exception) {
                Log.e("hui", "Error processing $uri: ${e.message}", e)
            } finally {
                processed++
                if (processed % 50 == 0) {
                    dao.upsertAll(entities.toList())
                    entities.clear()
                }
                onProgress?.invoke(processed, total)
            }
        }
        if (entities.isNotEmpty()) dao.upsertAll(entities)
    }

    // --- build index for all images in gallery (helper) ---
    suspend fun buildIndexForAllImages(context: Context, onProgress: ((Int, Int) -> Unit)? = null) {
        val uris = getAllImageUrisFromGallery(context)
        buildIndexFromUris(context, uris, onProgress = onProgress)
    }

    fun normalizeUri(uri: Uri): String {
        val uriStr = uri.toString()

        return when {
            // 🎯 Документы из медиахранилища (DocumentsContract)
            uriStr.contains("document/image") -> {
                // пример: content://com.android.providers.media.documents/document/image%3A1000012106
                uri.lastPathSegment
                    ?.substringAfter("image%3A")
                    ?.substringAfter("image:")
                    ?: uriStr
            }

            // 🎯 Обычный MediaStore URI
            uriStr.contains("/media/") -> {
                // пример: content://media/external/images/media/1000012106
                uri.lastPathSegment ?: uriStr
            }

            // 🎯 Downloads, например: content://com.android.providers.downloads.documents/document/123
            uriStr.contains("downloads") -> {
                uri.lastPathSegment?.substringAfter("document/") ?: uriStr
            }

            // 🎯 File path
            uri.scheme == "file" -> {
                // вернём только имя файла
                File(uri.path ?: "").name
            }

            // 🎯 Fallback — оставляем как есть
            else -> uriStr
        }
    }

    // --- find similar ---
    suspend fun findSimilar(queryEmbedding: FloatArray, queryUriString: String, topK: Int = 5): List<Pair<String, Float>> {
        val all = getAll()
        val queryId = normalizeUri(Uri.parse(queryUriString))
//        Log.e("hui", "all ${all} записей")

        return all.asSequence()
            .filter { normalizeUri(Uri.parse(it.uri)) != queryId } // теперь корректно исключает
            .map { it.uri to cosineSimilarity(queryEmbedding, it.embedding) }
            .sortedByDescending { it.second }
            .take(topK)
            .toList()
    }

    // helper: get embedding for uri
    suspend fun getEmbeddingForUri(uri: String): FloatArray? {
        return getByUri(uri)?.embedding
    }

    // --- migration: read old embeddings.json (если есть) и занести в Room ---
    /**
     * Ожидает формат JSON: List<{ "uri": "...", "embedding": [float, float, ...] }>
     * (совместим с прежней функцией saveEmbeddings/loadEmbeddings через Gson)
     */
    suspend fun migrateFromJsonIfExists(context: Context, jsonFileName: String = "embeddings.json") = withContext(Dispatchers.IO) {
        try {
            val file = File(context.filesDir, jsonFileName)
            if (!file.exists()) return@withContext
            val json = file.readText()
            val type = object : TypeToken<List<ImageEmbedding>>() {}.type
            val list: List<ImageEmbedding> = gson.fromJson(json, type)
            if (list.isNotEmpty()) {
                upsertAll(list)
                // optionally: delete old file
                // file.delete()
            }
        } catch (e: Exception) {
            Log.e("hui", "Migration from json failed: ${e.message}", e)
        }
    }

    // ----------------- internal helpers -----------------
    private fun floatArrayToBytes(array: FloatArray): ByteArray {
        val bb = ByteBuffer.allocate(array.size * 4).order(ByteOrder.nativeOrder())
        for (f in array) bb.putFloat(f)
        return bb.array()
    }

    private fun byteArrayToFloatArray(bytes: ByteArray): FloatArray {
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder())
        val out = FloatArray(bytes.size / 4)
        var idx = 0
        while (bb.remaining() >= 4) {
            out[idx++] = bb.getFloat()
        }
        return out
    }

    private fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        var dot = 0f
        var na = 0f
        var nb = 0f
        val len = minOf(a.size, b.size)
        for (i in 0 until len) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        val denom = sqrt(na) * sqrt(nb)
        return if (denom == 0f) 0f else dot / denom
    }

    // internal helper to load scaled bitmap similar to previous implementation (safe for content URIs)
    private fun loadScaledBitmapFromUri(context: Context, uri: Uri, width: Int, height: Int): Bitmap? {
        return try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                // first read bounds
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                FileInputStream(pfd.fileDescriptor).use { fis ->
                    BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, options)
                }

                // calculate sample
                var inSampleSize = 1
                val (outH, outW) = options.outHeight to options.outWidth
                if (outH > height || outW > width) {
                    val halfH = outH / 2
                    val halfW = outW / 2
                    while ((halfH / inSampleSize) >= height && (halfW / inSampleSize) >= width) {
                        inSampleSize *= 2
                    }
                }

                val decodeOptions = BitmapFactory.Options().apply {
                    inSampleSize = inSampleSize
                    inJustDecodeBounds = false
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }

                val bmp = BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, decodeOptions)
                bmp?.let { Bitmap.createScaledBitmap(it, width, height, true) }
            }
        } catch (e: Exception) {
            Log.e("hui", "loadScaledBitmapFromUri failed for $uri : ${e.message}", e)
            null
        }
    }
}

// ----------------------------- Helpers: gallery URIs (reuse from your MainActivity) -----------------------------

fun getAllImageUrisFromGallery(context: Context): List<Uri> {
    val uris = mutableListOf<Uri>()
    val projection = arrayOf(
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.DATE_ADDED
    )
    val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"

    val queryUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    context.contentResolver.query(queryUri, projection, null, null, sortOrder)?.use { cursor ->
        val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
        while (cursor.moveToNext()) {
            val id = cursor.getLong(idCol)
            val uri = ContentUris.withAppendedId(queryUri, id)
            uris.add(uri)
        }
    }
    return uris
}
