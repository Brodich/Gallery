// MainActivity.kt
package com.example.galleryshittogether

//!!!! adb shell setprop log.tag.DBG DEBUG

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encodeToString
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.concurrent.thread

//import kotlinx.coroutines.withContext
//import java.io.File
//import java.nio.ByteBuffer
//import java.nio.ByteOrder

//import com.google.accompanist.swipetodismiss.SwipeToDismiss
//import com.google.accompanist.swipetodismiss.DismissDirection
//import com.google.accompanist.swipetodismiss.DismissValue
//import com.google.accompanist.swipetodismiss.rememberDismissState

val Context.dataStore by preferencesDataStore("gallery_prefs")

object UriSerializer : KSerializer<Uri> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("Uri", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: Uri) {
        encoder.encodeString(value.toString())
    }

    override fun deserialize(decoder: Decoder): Uri {
        return decoder.decodeString().toUri()
    }
}

// *Примечание для List<Uri>:
// Обычно, если у вас есть KSerializer<T>, то для List<T> он применяется автоматически.
// Однако, если возникают проблемы, или для большей явности, можно создать сериализатор для списка:
object ListUriSerializer : KSerializer<List<Uri>> {
    private val listSerializer = ListSerializer(UriSerializer)
    override val descriptor: SerialDescriptor = listSerializer.descriptor

    override fun serialize(encoder: Encoder, value: List<Uri>) {
        listSerializer.serialize(encoder, value)
    }

    override fun deserialize(decoder: Decoder): List<Uri> {
        return listSerializer.deserialize(decoder)
    }
}

//MutableList
@Serializable // <-- GalleryFolder помечен
data class GalleryFolder(
    val name: String,
    @Serializable(with = UriSerializer::class) // Используем наш сериализатор
    val previewUri: Uri,
    val count: Int,
    val latestDate: Long,
    @Serializable(with = ListUriSerializer::class) // Или см. примечание ниже*
    val photos: List<Uri>,

//    val mode_embedding: String? = "static",
//    val embedding: Long?,
    // новые поля
    val description: String = "",
    val autoByImage: Boolean = true,
    val autoByDescription: Boolean = false,
    val isCustom: Boolean = false,

    // <-- новый опциональный центройд (float list). null = ещё не вычислен.
    val centroid: List<Float>? = null
)

//@Serializable // <-- GalleryFolder помечен
//data class Photo(
//    @Serializable(with = UriSerializer::class) // Используем наш сериализатор
//    val photos: Uri,
//
//    // новые поля
//    val reznet_embending: R.integer? = null,
//    val facenet_embending: R.integer? = null // эмбендинг лица у фотки может быть нулом, не все фотки это лица
//
//)


class MainActivity : ComponentActivity() {
    private lateinit var dataStoreManager: DataStoreManager

    // permission launcher
    private val requestPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                loadMediaAsync()
            } else {
                Toast.makeText(this, "Нет доступа к фото. Разрешение необходимо.", Toast.LENGTH_SHORT).show()
            }
        }

    private val _systemFolders = mutableStateListOf<GalleryFolder>()
    private val systemFolders: List<GalleryFolder> get() = _systemFolders

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dataStoreManager = DataStoreManager(this)
        Log.e("DEBUG", "onCreate called, BuildConfig.DEBUG=pohui")
        Log.e("DEBUG", "govno")

//        Log.isLoggable("DEBUG", 1)
        Log.println(Log.DEBUG, "DEBUG", "my message");

        // ---------- ИНИЦИАЛИЗАЦИЯ EmbeddingProvider и репозитория ----------
        // Инициализируем синглтон-экстрактор (загрузит модель один раз)
        try {
            EmbeddingProvider.init(applicationContext, modelName = "model.tflite", numThreads = 2)
        } catch (e: Exception) {
            Log.e("MYDBG", "EmbeddingProvider.init failed: ${e.message}", e)
        }

        // Создаём DB и Repository
        try {
            val db = EmbeddingDatabase.getInstance(applicationContext)
            Log.e("hui", "db ok: $db")
        } catch (e: Exception) {
            Log.e("hui", "DB init error: ${e.message}", e)
        }
        val db = EmbeddingDatabase.getInstance(applicationContext)

        val embeddingRepository = EmbeddingRepository(db) { EmbeddingProvider.get() }

        // Если есть старые embeddings.json — мигрируем (в фоне)
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                embeddingRepository.migrateFromJsonIfExists(applicationContext)
            } catch (e: Exception) {
                Log.e("MYDBG", "Migration error: ${e.message}", e)
            }
        }
        // ---------- /инициализация ----------

        // создаём ViewModel с dataStoreManager и embeddingRepository
        val factory = GalleryViewModelFactory(dataStoreManager, embeddingRepository)
        val viewModel: GalleryViewModel by viewModels { factory }

        // если нужно, запросим разрешение при старте
        val neededPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

        if (ContextCompat.checkSelfPermission(this, neededPermission) == PackageManager.PERMISSION_GRANTED) {
            loadMediaAsync()
        } else {
            // запросим
            requestPermissionLauncher.launch(neededPermission)
        }

        // Перенёс логику индексации на использование репозитория и провайдера
        lifecycleScope.launch {
            try {
                // получаем все uri (это быстро, т.к. cursor). Если у тебя большая галерея, можно запускать в IO.
                val allUris = withContext(Dispatchers.IO) { getAllImageUrisFromGallery(this@MainActivity) }
                val totalImages = allUris.size

                // загружаем уже сохраненные эмбеддинги из Room
                val existingEmb = withContext(Dispatchers.IO) { embeddingRepository.getAll() }
                val existingCount = existingEmb.size

                Log.e("MYDBG", "Всего фото = $totalImages, уже проиндексировано = $existingCount")

                if (existingCount < totalImages) {
                    val missing = totalImages - existingCount
                    Toast.makeText(this@MainActivity, "Найдено $missing новых фото — индексирую...", Toast.LENGTH_LONG).show()

                    // Запускаем buildIndex через репозиторий (будет работать в IO)
                    withContext(Dispatchers.IO) {
                        embeddingRepository.buildIndexFromUris(
                            context = this@MainActivity,
                            uris = allUris,
                            targetWidth = 224,
                            targetHeight = 224,
                            onProgress = { processed, total ->
//                                Log.e("MYDBG", "Index progress: $processed / $total")
                            }
                        )
                    }

                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@MainActivity, "Индекс обновлён", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    Log.e("MYDBG", "Индекс в порядке — ничего делать не нужно")
                }

            } catch (e: Exception) {
                e.printStackTrace()
                File(filesDir, "crash_log.txt").writeText(Log.getStackTraceString(e))
                Toast.makeText(this@MainActivity, "Ошибка при построении индекса: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }

        setContent {
            val userFolders by viewModel.folders.collectAsState()
            val foldersToShow = userFolders

            AppContent(
                foldersToShow = foldersToShow,
                viewModel = viewModel
            )
        }
    }

    override fun onDestroy() {
        EmbeddingProvider.close()
        super.onDestroy()
    }

    // Асинхронная загрузка медиа и группировка в альбомы
    private fun loadMediaAsync() {
        thread {
//            val foldersList = mutableListOf<GalleryFolder>()

            val projection = mutableListOf<String>().apply {
                add(MediaStore.Images.Media._ID)
                // RELATIVE_PATH доступен API 29+, добавим, если есть
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(MediaStore.Images.Media.RELATIVE_PATH)
                add(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                add(MediaStore.Images.Media.DATE_TAKEN)
                add(MediaStore.Images.Media.DATE_ADDED)
                add(MediaStore.Files.FileColumns.MEDIA_TYPE)
                add(MediaStore.Files.FileColumns.MIME_TYPE)
                add(MediaStore.Files.FileColumns.DATE_MODIFIED)
            }.toTypedArray()

//            val sortOrder = "${MediaStore.Images.Media.DATE_TAKEN} DESC"

            val folderMap = mutableMapOf<String, MutableList<Pair<Uri, Long>>>()
            val allList = mutableListOf<Pair<Uri, Long>>()

            val selection = "${MediaStore.Files.FileColumns.MIME_TYPE} LIKE ?"
            val selectionArgs = arrayOf("image/%")

            val sortOrder = "${MediaStore.Files.FileColumns.DATE_ADDED} DESC"

//            val queryUri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val queryUri = MediaStore.Files.getContentUri("external")

            contentResolver.query(
                queryUri,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MIME_TYPE)
                val bucketCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME)
                val pathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                    cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.RELATIVE_PATH) else -1
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_ADDED)

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val mime = cursor.getString(mimeCol) ?: ""
                    if (!mime.startsWith("image/")) continue

                    val bucket = if (bucketCol >= 0) cursor.getString(bucketCol) ?: "" else ""
//                    val relPath = if (relPathCol >= 0) cursor.getString(relPathCol) ?: "" else ""

                    val relPath = if (pathCol >= 0) cursor.getString(pathCol) ?: "" else ""
                    val date = if (dateCol >= 0) cursor.getLong(dateCol) else System.currentTimeMillis()

//                    val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                    val uri = ContentUris.withAppendedId(queryUri, id)

                    val folderKey = when {
                        relPath.contains("DCIM/Camera", true) || bucket.contains("Camera", true) -> "Camera"
                        relPath.contains("Screenshots", true) || bucket.contains("Screenshots", true) -> "Screenshots"
                        else -> "Downloads"
                    }

                    folderMap.getOrPut(folderKey) { mutableListOf() }.add(uri to date)
                    allList.add(uri to date)
                }
            }

            // Сформируем объекты альбомов
            val foldersList = mutableListOf<GalleryFolder>()

            // Camera, Screenshots, Downloads
            val cameraList = folderMap["Camera"]?.sortedByDescending { it.second } ?: emptyList()
            if (cameraList.isNotEmpty()) {
                foldersList.add(
                    GalleryFolder(
                        name = "Camera",
                        previewUri = cameraList.first().first,
                        count = cameraList.size,
                        latestDate = cameraList.first().second,
                        photos = cameraList.map { it.first }
                    )
                )
            }

            val screenshotsList = folderMap["Screenshots"]?.sortedByDescending { it.second } ?: emptyList()
            if (screenshotsList.isNotEmpty()) {
                foldersList.add(
                    GalleryFolder(
                        name = "Screenshots",
                        previewUri = screenshotsList.first().first,
                        count = screenshotsList.size,
                        latestDate = screenshotsList.first().second,
                        photos = screenshotsList.map { it.first }
                    )
                )
            }

            // Downloads = все остальные (если есть)
            val downloadsList = folderMap["Downloads"]?.sortedByDescending { it.second } ?: emptyList()
            if (downloadsList.isNotEmpty()) {
                foldersList.add(
                    GalleryFolder(
                        name = "Downloads",
                        previewUri = downloadsList.first().first,
                        count = downloadsList.size,
                        latestDate = downloadsList.first().second,
                        photos = downloadsList.map { it.first }
                    )
                )
            }

            // All (всe фото)
            if (allList.isNotEmpty()) {
                val sortedAll = allList.sortedByDescending { it.second }
                foldersList.add(
                    GalleryFolder(
                        name = "All",
                        previewUri = sortedAll.first().first,
                        count = sortedAll.size,
                        latestDate = sortedAll.first().second,
                        photos = sortedAll.map { it.first }
                    )
                )
            }

            // Если какие-то каталоги отсутствуют — всё равно хотим показать карточки (пустые),
            // но пользователь сказал что у него есть фото, поэтому обычно foldersList не пуст.
            // Обновляем состояние UI
//            runOnUiThread {
//                _folders.clear()
//                // вставляем в порядке Camera, Screenshots, Downloads, All (если существуют)
//                // Если не хотим пропускать отсутствующие, можем добавить заглушки; но пока только реальные.
//                _folders.addAll(foldersList)
//            }
            runOnUiThread {
                _systemFolders.clear()
                _systemFolders.addAll(foldersList)
            }

//            systemFolders = foldersList

        }
    }
}


class DataStoreManager(private val context: Context) {
    private val CUSTOM_FOLDERS_KEY = stringPreferencesKey("custom_folders")
    private val json = Json { ignoreUnknownKeys = true }

    val customFolders: Flow<List<GalleryFolder>> = context.dataStore.data
        .map { prefs ->
            prefs[CUSTOM_FOLDERS_KEY]?.let { jsonStr ->
                try {
                    json.decodeFromString<List<GalleryFolder>>(jsonStr)
                } catch (e: Exception) {
                    emptyList()
                }
            } ?: emptyList()
        }

    suspend fun saveFolders(folders: List<GalleryFolder>) {
        context.dataStore.edit { prefs ->
            prefs[CUSTOM_FOLDERS_KEY] = json.encodeToString(folders)
        }
    }
}

object Placeholder {
    val EMPTY_ALBUMZ: Uri = Uri.parse("android.resource://com.example.galleryshittogether/drawable/placeholder")
    val BALL: Uri = Uri.parse("android.resource://com.example.galleryshittogether/drawable/ball")
}

class GalleryViewModel(
    val dataStoreManager: DataStoreManager,
    val embeddingRepository: EmbeddingRepository
) : ViewModel() {
    // состояние — список папок
    private val _folders = MutableStateFlow<List<GalleryFolder>>(emptyList())
    val folders: StateFlow<List<GalleryFolder>> = _folders

    // Тут можно хранить выделенные фотки
    private val _selectedUris = mutableListOf<Uri>()
    val selectedUris: List<Uri> get() = _selectedUris

    init {
        // при старте загружаем сохранённые папки из DataStore
        viewModelScope.launch {
            dataStoreManager.customFolders.collect { saved ->
                _folders.value = saved
            }
        }
    }

    fun toggleSelection(uri: Uri) {
        if (_selectedUris.contains(uri)) _selectedUris.remove(uri) else _selectedUris.add(uri)
    }

    fun clearSelection() {
        _selectedUris.clear()
    }

    // Удаление из папки (например, просто убираем из списка в UI)
    fun deleteFromFolder(folder: GalleryFolder, uris: List<Uri>) {
        val updatedPhotos = folder.photos.filterNot { it in uris }

        val newPreview = if (updatedPhotos.isNotEmpty()) {
            updatedPhotos.first()
        } else {
            Placeholder.EMPTY_ALBUMZ
        }

        val updatedFolder = folder.copy(
            photos = updatedPhotos,
            count = folder.count - uris.size,
            previewUri = newPreview
        )

        val updatedList = _folders.value.map { if (it == folder) updatedFolder else it }

        viewModelScope.launch {
            dataStoreManager.saveFolders(updatedList)
            _folders.value = updatedList
        }
        clearSelection()
    }

    fun addToFolder(folder: GalleryFolder, newPhotos: List<Uri>): GalleryFolder {
        return folder.copy(
            photos = folder.photos + newPhotos
        )
    }

    fun deleteFromDevice(uris: List<Uri>) {
        println("Удаляем с устройства: $uris")
        clearSelection()
    }

    fun sharePhotos(uris: List<Uri>) {
        println("Шерим: $uris")
    }

    // helper: усреднить список FloatArray -> FloatArray
    private fun averageEmbeddings(list: List<FloatArray>): FloatArray {
        val size = list.first().size
        val res = FloatArray(size)
        for (arr in list) {
            for (i in 0 until size) res[i] += arr[i]
        }
        for (i in 0 until size) res[i] = res[i] / list.size.toFloat()
        return res
    }

    /**
     * Попытаться вычислить центройд для папки (если есть эмбеддинги хотя бы для одной фотки).
     * Сохраняет обновлённую версию папки в DataStore и обновляет _folders.
     * Возвращает true если центройд посчитан и сохранен.
     */
//    fun computeAndSaveCentroid(folder: GalleryFolder, onResult: ((Boolean) -> Unit)? = null) {
//        viewModelScope.launch(Dispatchers.IO) {
//            try {
//                // получаем эмбеддинги для фоток папки
//                val listEmb = folder.photos.mapNotNull { uri ->
//                    try {
//                        embeddingRepository.getByUri(uri.toString())?.embedding
//                    } catch (e: Exception) {
//                        Log.e("hui", "computeAndSaveCentroid: embeddingRepository${e}")
//                        null
//                    }
//                }
//                Log.e("hui", "computeCentroid=====${listEmb}")
//                Log.e("hui", "folder.photos=====${folder.photos}")
//                if (listEmb.isEmpty()) {
//                    Log.e("hui", "computeCentroid: no embeddings found for folder=${folder.name}")
//                    withContext(Dispatchers.Main) { onResult?.invoke(false) }
//                    return@launch
//                }
//
//                val centroidArr = averageEmbeddings(listEmb)
//                val centroidList = centroidArr.toList()
//                val updatedFolder = folder.copy(centroid = centroidList)
//
//                // сохраняем в DataStore
//                val updatedList = _folders.value.map { if (it == folder) updatedFolder else it }
//                dataStoreManager.saveFolders(updatedList)
//                withContext(Dispatchers.Main) {
//                    _folders.value = updatedList
//                    Log.e("hui", "computeCentroid: saved centroid for ${folder.name}, len=${centroidArr.size}")
//                    onResult?.invoke(true)
//                }
//            } catch (e: Exception) {
//                Log.e("hui", "computeCentroid failed: ${e.message}", e)
//                withContext(Dispatchers.Main) { onResult?.invoke(false) }
//            }
//        }
//        // отладка — проверьте один URI (в UI, после создания папки)
//        viewModelScope.launch(Dispatchers.IO) {
//            val sample = folder.photos.firstOrNull()?.toString()
//            sample?.let {
//                val byUri = embeddingRepository.getByUri(it)
//                Log.e("MYDBG", "getByUri($it) => ${byUri != null}, size=${byUri?.embedding?.size}")
//                val all = embeddingRepository.getAll()
//                Log.e("MYDBG", "Total embeddings in DB = ${all.size}. Sample head: ${all.take(5).map { it.uri }}")
//            }
//        }
//
//    }
    fun computeAndSaveCentroid(context: Context, folder: GalleryFolder, onResult: ((Boolean)->Unit)? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val embeddings = mutableListOf<FloatArray>()
                var missing = 0

                for (uri in folder.photos) {
                    val uriStr = uri.toString()
                    // сначала пробуем прочитать уже готовый embedding
                    val embEntity = embeddingRepository.getByUriRobust(uriStr)
                    if (embEntity != null) {
                        embeddings.add(embEntity.embedding)
                        continue
                    }

                    // нет — попробуем создать для этого uri (если возможно)
                    val created = try {
                        embeddingRepository.ensureEmbeddingForUri(context = context, uri = uri) // <- НУЖЕН context
                    } catch (e: Exception) {
                        Log.e("GalleryViewModel", "ensureEmbedding error for $uri: ${e.message}", e)
                        false
                    }

                    if (created) {
                        embeddingRepository.getByUriRobust(uriStr)?.let { embeddings.add(it.embedding) }
                    } else {
                        missing++
                    }
                }

                if (embeddings.isEmpty()) {
                    Log.d("GalleryViewModel", "computeCentroid: no embeddings after attempts for folder=${folder.name}, missing=$missing")
                    withContext(Dispatchers.Main) { onResult?.invoke(false) }
                    return@launch
                }

                // average
                val size = embeddings.first().size
                val centroid = FloatArray(size)
                for (e in embeddings) for (i in 0 until size) centroid[i] += e[i]
                for (i in 0 until size) centroid[i] = centroid[i] / embeddings.size.toFloat()

                val updatedFolder = folder.copy(centroid = centroid.toList())
                val updatedList = _folders.value.map { if (it == folder) updatedFolder else it }
                dataStoreManager.saveFolders(updatedList)
                withContext(Dispatchers.Main) {
                    _folders.value = updatedList
                    onResult?.invoke(true)
                }
            } catch (e: Exception) {
                Log.e("GalleryViewModel", "computeCentroid failed: ${e.message}", e)
                withContext(Dispatchers.Main) { onResult?.invoke(false) }
            }
        }
    }


    /**
     * Быстрый синхронный запрос (не suspend) — возвращает centroid если уже есть в сохранённой версии папки.
     */
    fun getSavedCentroid(folder: GalleryFolder): FloatArray? {
        return folder.centroid?.let { it.toFloatArray() }
    }

    fun addCustomFolder(folder: GalleryFolder) {
        viewModelScope.launch {
            val updated = listOf(folder) + _folders.value
            dataStoreManager.saveFolders(updated)
            _folders.value = updated

            // Запускаем вычисление центройда в фоне (если в БД есть эмбеддинги для фото)
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    val embeddings = folder.photos.mapNotNull { uri ->
                        embeddingRepository.getByUri(uri.toString())?.embedding
                    }
                    if (embeddings.isNotEmpty()) {
                        val centroid = averageEmbeddings(embeddings)
                        val centroidList = centroid.toList()
                        val newFolder = folder.copy(centroid = centroidList)
                        // Обновляем сохранённый список в DataStore
                        val updated2 = listOf(newFolder) + _folders.value.filter { it != folder }
                        dataStoreManager.saveFolders(updated2)
                        withContext(Dispatchers.Main) { _folders.value = updated2 }
                    }
                } catch (e: Exception) {
                    // логируем, но не ломаем UI
                    Log.e("hui", "compute centroid failed: ${e.message}", e)
                }
            }
        }
    }

    fun deleteFolder(folder: GalleryFolder) {
        viewModelScope.launch {
            val updated = _folders.value.filter { it != folder }
            dataStoreManager.saveFolders(updated)
            _folders.value = updated
        }
    }

    fun updateFolder(old: GalleryFolder, new: GalleryFolder) {
        viewModelScope.launch {
            val updated = _folders.value.map { if (it == old) new else it }
            dataStoreManager.saveFolders(updated)
            _folders.value = updated

            // Если фото изменились — пересчитать центройд
            if (old.photos != new.photos) {
                viewModelScope.launch(Dispatchers.IO) {
                    try {
                        val embeddings = new.photos.mapNotNull { uri ->
                            embeddingRepository.getByUri(uri.toString())?.embedding
                        }
                        val updatedFolder = if (embeddings.isNotEmpty()) {
                            val centroid = averageEmbeddings(embeddings)
                            new.copy(centroid = centroid.toList())
                        } else new.copy(centroid = null)

                        val updatedList = _folders.value.map { if (it == new) updatedFolder else it }
                        dataStoreManager.saveFolders(updatedList)
                        withContext(Dispatchers.Main) { _folders.value = updatedList }
                    } catch (e: Exception) {
                        Log.e("GalleryViewModel", "recompute centroid failed: ${e.message}", e)
                    }
                }
            }
        }
    }
}



class GalleryViewModelFactory(
    private val dataStoreManager: DataStoreManager,
    private val embeddingRepository: EmbeddingRepository
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(GalleryViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return GalleryViewModel(dataStoreManager, embeddingRepository) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}


