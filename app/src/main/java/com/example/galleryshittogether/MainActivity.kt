// MainActivity.kt
package com.example.galleryshittogether

import android.Manifest
import android.app.Activity
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import java.io.File
import java.io.FileOutputStream
import java.lang.Exception
import kotlin.concurrent.thread

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.Serializable

import kotlinx.serialization.*
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.*
import kotlinx.serialization.encoding.*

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

@Serializable // <-- GalleryFolder помечен
data class GalleryFolder(
    val name: String,
    @Serializable(with = UriSerializer::class) // Используем наш сериализатор
    val previewUri: Uri,
    val count: Int,
    val latestDate: Long,
    @Serializable(with = ListUriSerializer::class) // Или см. примечание ниже*
    val photos: List<Uri>,

    // новые поля
    val description: String = "",
    val autoByImage: Boolean = true,
    val autoByDescription: Boolean = false,
    val isCustom: Boolean = false
)



class MainActivity : ComponentActivity() {
    private lateinit var dataStoreManager: DataStoreManager

    // mutable list observed by Compose
//    private val _folders = mutableStateListOf<GalleryFolder>()
//    val folders: List<GalleryFolder> get() = _folders

//    private val _folders = MutableStateFlow<List<GalleryFolder>>(emptyList())
//    val folders: StateFlow<List<GalleryFolder>> = _folders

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

        // создаём ViewModel с dataStoreManager
        val factory = GalleryViewModelFactory(dataStoreManager)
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

        setContent {
//            val folders by viewModel.folders.collectAsState()
            val userFolders by viewModel.folders.collectAsState()
            val foldersToShow = systemFolders + userFolders

            AppContent(
                folders = foldersToShow
//            AppContent(
//                folders = folders
                ,onFolderClick = { folder -> openFolderScreen(folder) }
//                onAddCustomFolder = { folder -> addCustomFolder(folder) }
                ,onAddCustomFolder = { folder -> viewModel.addCustomFolder(folder) }

//                ,dataStoreManager = dataStoreManager
            )
        }
    }

    private fun openFolderScreen(folder: GalleryFolder) {
        // просто переключаем UI внутри Compose через mutable state —
        // мы уже передаём обработчик в composable, поэтому тут ничего не делаем.
        // (logic handled in Compose via callbacks)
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
//                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
//                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)
//                val bucketCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
//                val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
//                    cursor.getColumnIndexOrThrow(MediaStore.Images.Media.RELATIVE_PATH) else -1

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


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppContent(
    folders: List<GalleryFolder>,
    onFolderClick: (GalleryFolder) -> Unit,
    onAddCustomFolder: (GalleryFolder) -> Unit
//    , dataStoreManager: DataStoreManager
) {
//    val customFolders by dataStoreManager.customFolders.collectAsState(initial = emptyList())
    var selectedFolder by remember { mutableStateOf<GalleryFolder?>(null) }
    val context = LocalContext.current

    // launcher для выбора нескольких изображений (создание кастомной папки)
    val pickMultipleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        // result handled in dialog by storing tempName in closure — to simplify, use composition local state below
    }

    // We'll implement picker inside AddFolderDialog using its own launcher so we can pass the folder name.
    // For now, manage dialog state:
    var showAddDialog by remember { mutableStateOf(false) }
    var pendingFolderName by remember { mutableStateOf("") }

    // Separate launcher defined here so we can access pendingFolderName
    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris != null && uris.isNotEmpty()) {
            // try to persist permission
            val act = context as? Activity
            if (act != null) {
                for (u in uris) {
                    try {
                        act.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } catch (_: Exception) { }
                }
            }

            val folder = GalleryFolder(
                name = pendingFolderName.ifBlank { "Custom" },
                previewUri = uris.first(),
                count = uris.size,
                latestDate = System.currentTimeMillis(),
                photos = uris
            )

            onAddCustomFolder(folder)   // 👈 теперь сразу готовый объект
//            onAddCustomFolder(pendingFolderName.ifBlank { "Custom" }, uris)
            showAddDialog = false
            pendingFolderName = ""
        } else {
            // no selection
            showAddDialog = false
            pendingFolderName = ""
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Gallery") },
                actions = {
                    IconButton(onClick = { showAddDialog = true }) {
                        Icon(Icons.Default.Add, contentDescription = "Add folder")
                    }
                }
            )
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            if (selectedFolder != null) {
                // photos screen
                PhotosScreen(folder = selectedFolder!!, onBack = { selectedFolder = null })
            } else {
                // main folders screen
                if (folders.isEmpty()) {
                    // show loading / placeholder
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(12.dp))
                        Text("Загрузка фотографий...")
                    }
                } else {
                    GalleryFoldersScreen(folders = folders, onFolderClick = { folder ->
                        selectedFolder = folder
                    })
                }
            }

            if (showAddDialog) {
                AlertDialog(
                    onDismissRequest = { showAddDialog = false },
                    confirmButton = {
                        TextButton(onClick = {
                            // launch document picker for images
                            // allow multiple selection, MIME types image/*
                            pendingFolderName = pendingFolderName.ifBlank { "Custom" }
                            pickLauncher.launch(arrayOf("image/*"))
                        }) {
                            Text("Выбрать фотографии")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = {
                            showAddDialog = false
                            pendingFolderName = ""
                        }) {
                            Text("Отмена")
                        }
                    },
                    title = { Text("Создать папку") },
                    text = {
                        Column {
                            Text("Введите название папки:")
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = pendingFolderName,
                                onValueChange = { pendingFolderName = it },
                                placeholder = { Text("Название") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("После нажатия \"Выбрать фотографии\" откроется выбор изображений.")
                        }
                    }
                )
            }
        }
    }
}

//fun addCustomFolder(folder: GalleryFolder) {
//    if (folder.photos.isEmpty()) return
//
//    // даём права на доступ к фоткам
//    for (uri in folder.photos) {
//        try {
//            contentResolver.takePersistableUriPermission(
//                uri,
//                Intent.FLAG_GRANT_READ_URI_PERMISSION
//            )
//        } catch (_: Exception) { }
//    }
//
//    runOnUiThread {
//        _folders.add(0, folder)
//
//        // тут же сохраняем обновлённый список в DataStore
////            lifecycleScope.launch {
////                dataStoreManager.saveFolders(_folders) // <- твой метод сохранения
////            }
//    }
//}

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


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotosScreen(folder: GalleryFolder, onBack: () -> Unit) {
    val context = LocalContext.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(folder.name) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            contentPadding = PaddingValues(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            items(folder.photos) { uri ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                ) {
                    // AndroidView + ImageView + Glide ensures consistent centerCrop behavior
                    AndroidView(
                        factory = { ctx ->
                            ImageView(ctx).apply {
                                scaleType = ImageView.ScaleType.CENTER_CROP
                                layoutParams = ViewGroup.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            }
                        },
                        update = { imageView ->
                            Glide.with(context)
                                .load(uri)
                                // thumbnail для low-res
                                .thumbnail(0.1f)
                                .placeholder(ColorDrawable(Color.LightGray.toArgb())) // skeleton до загрузки
                                .centerCrop()
                                .diskCacheStrategy(DiskCacheStrategy.AUTOMATIC)
                                .into(imageView)
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }
}

@Composable
fun GalleryFoldersScreen(folders: List<GalleryFolder>, onFolderClick: (GalleryFolder) -> Unit) {

//fun GalleryScreen(vm: GalleryViewModel = viewModel()) {

    val spacing: Dp = 8.dp

//    val customFolders by vm.customFolders.collectAsState()

    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        contentPadding = PaddingValues(spacing),
        verticalArrangement = Arrangement.spacedBy(spacing),
        horizontalArrangement = Arrangement.spacedBy(spacing),
        modifier = Modifier.fillMaxSize()
    ) {
        items(folders) { folder ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onFolderClick(folder) }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.LightGray)
                ) {
                    if (folder.previewUri == Uri.EMPTY) {
                        // placeholder
                        Box(
                            modifier = Modifier
                                .fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(folder.name)
                        }
                    } else {
                        AndroidView(
                            factory = { ctx ->
                                ImageView(ctx).apply {
                                    scaleType = ImageView.ScaleType.CENTER_CROP
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                }
                            },
                            update = { imageView ->
                                Glide.with(imageView.context)
                                    .load(folder.previewUri)
                                    .centerCrop()
                                    .into(imageView)
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(text = folder.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                    Text(text = "${folder.count}", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                }
            }
        }
    }
}

class GalleryViewModel(
    private val dataStoreManager: DataStoreManager
) : ViewModel() {

    // состояние — список папок
    private val _folders = MutableStateFlow<List<GalleryFolder>>(emptyList())
    val folders: StateFlow<List<GalleryFolder>> = _folders.asStateFlow()

    init {
        // при старте загружаем сохранённые папки из DataStore
        viewModelScope.launch {
            dataStoreManager.customFolders.collect { saved ->
                _folders.value = saved
            }
        }
    }

    fun addCustomFolder(folder: GalleryFolder) {
        viewModelScope.launch {
            val updated = listOf(folder) + _folders.value
//            dataStoreManager.saveCustomFolders(updated)
            dataStoreManager.saveFolders(updated)
            _folders.value = updated
        }
    }

    fun deleteFolder(folder: GalleryFolder) {
        viewModelScope.launch {
            val updated = _folders.value.filter { it != folder }
//            dataStoreManager.saveCustomFolders(updated)
            dataStoreManager.saveFolders(updated)

            _folders.value = updated
        }
    }

    fun updateFolder(old: GalleryFolder, new: GalleryFolder) {
        viewModelScope.launch {
            val updated = _folders.value.map { if (it == old) new else it }
            dataStoreManager.saveFolders(updated)
//            dataStoreManager.saveCustomFolders(updated)
            _folders.value = updated
        }
    }
}



class GalleryViewModelFactory(
    private val dataStoreManager: DataStoreManager
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(GalleryViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return GalleryViewModel(dataStoreManager) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}
