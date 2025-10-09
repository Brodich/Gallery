package com.example.galleryshittogether

import android.content.Context
import android.graphics.Bitmap
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.DataType
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import kotlin.math.max

class EmbeddingExtractor(context: Context, numThreads: Int = 2) {
    val interpreter: Interpreter

    init {
        val model = loadModelFile(context, "model.tflite")
        val opts = Interpreter.Options().apply { setNumThreads(numThreads) }
        interpreter = Interpreter(model, opts)
    }

    fun close() {
        try { interpreter.close() } catch (_: Exception) {}
    }

    private fun loadModelFile(context: Context, modelName: String): MappedByteBuffer {
        val afd = context.assets.openFd(modelName)
        val inputStream = FileInputStream(afd.fileDescriptor)
        val fc = inputStream.channel
        return fc.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.declaredLength)
    }

    // --------- Public API: можно вызывать с Bitmap или с ByteBuffer ----------
    fun extractEmbedding(bitmap: Bitmap): FloatArray {
        val inputBuffer = convertBitmapToByteBuffer(bitmap)
        return extractEmbedding(inputBuffer)
    }

    fun extractEmbedding(inputBuffer: ByteBuffer): FloatArray {
        inputBuffer.rewind()

        // инфо о выходном тензоре
        val outputTensor = interpreter.getOutputTensor(0)
        val outputShape = outputTensor.shape() // пример: [1,512,1,1]
        val outputType = outputTensor.dataType() // обычно FLOAT32

        // создаём Java-объект нужной структуры (например Array(1){ Array(512){ FloatArray(1) } })
        val outputContainer = createOutputContainer(outputShape, outputType)

        // Запускаем
        interpreter.run(inputBuffer, outputContainer)

        // Преобразуем в плоский FloatArray и вернём
        return flattenOutput(outputContainer)
    }

    // ----------------- вспомогательные функции -----------------

    private fun createOutputContainer(shape: IntArray, dtype: DataType): Any {
        // Поддерживаем FLOAT32 (самый частый кейс)
        // Поддержим до 4-мерного вывода; если нужно - можно расширить.
        when (shape.size) {
            1 -> {
                return FloatArray(shape[0])
            }
            2 -> {
                return Array(shape[0]) { FloatArray(shape[1]) }
            }
            3 -> {
                return Array(shape[0]) { Array(shape[1]) { FloatArray(shape[2]) } }
            }
            4 -> {
                return Array(shape[0]) { Array(shape[1]) { Array(shape[2]) { FloatArray(shape[3]) } } }
            }
            else -> throw IllegalArgumentException("Unsupported output rank: ${shape.size}")
        }
    }

    private fun flattenOutput(output: Any): FloatArray {
        // Определяем глубину и распаковываем в один FloatArray
        return when (output) {
            is FloatArray -> output
            is Array<*> -> {
                // Узнаём глубину: Array< FloatArray > => rank 2; Array<Array<FloatArray>> => rank3 etc.
                // Для простоты поддерживаем до 4 уровней (как выше).
                when {
                    output.isNotEmpty() && output[0] is FloatArray -> { // rank 2
                        val arr0 = output as Array<FloatArray>
                        val total = arr0.sumOf { it.size }
                        val res = FloatArray(total)
                        var idx = 0
                        for (i in arr0) {
                            for (v in i) res[idx++] = v
                        }
                        res
                    }
                    output.isNotEmpty() && output[0] is Array<*> && (output[0] as Array<*>)[0] is FloatArray -> { // rank3
                        val a = output as Array<Array<FloatArray>>
                        val total = a.sumOf { outer -> outer.sumOf { it.size } }
                        val res = FloatArray(total)
                        var idx = 0
                        for (i in a) {
                            for (j in i) {
                                for (v in j) res[idx++] = v
                            }
                        }
                        res
                    }
                    output.isNotEmpty() && output[0] is Array<*> && (output[0] as Array<*>)[0] is Array<*> && ((output[0] as Array<*>)[0] as Array<*>)[0] is FloatArray -> { // rank4
                        val a = output as Array<Array<Array<FloatArray>>>
                        val total = a.sumOf { a1 -> a1.sumOf { a2 -> a2.sumOf { it.size } } }
                        val res = FloatArray(total)
                        var idx = 0
                        for (i in a) {
                            for (j in i) {
                                for (k in j) {
                                    for (v in k) res[idx++] = v
                                }
                            }
                        }
                        res
                    }
                    else -> throw IllegalArgumentException("Unsupported output container type: ${output::class}")
                }
            }
            else -> throw IllegalArgumentException("Unsupported output container type: ${output::class}")
        }
    }

    private fun convertBitmapToByteBuffer(bitmap: Bitmap): ByteBuffer {
        val width = bitmap.width
        val height = bitmap.height
        val channels = 3
        val byteBuffer = ByteBuffer.allocateDirect(4 * width * height * channels).order(ByteOrder.nativeOrder())
        val intValues = IntArray(width * height)
        bitmap.getPixels(intValues, 0, width, 0, 0, width, height)
        // NHWC: r,g,b
        for (pixel in intValues) {
            val r = ((pixel shr 16) and 0xFF) / 255.0f
            val g = ((pixel shr 8) and 0xFF) / 255.0f
            val b = (pixel and 0xFF) / 255.0f
            byteBuffer.putFloat(r)
            byteBuffer.putFloat(g)
            byteBuffer.putFloat(b)
        }
        byteBuffer.rewind()
        return byteBuffer
    }
}
