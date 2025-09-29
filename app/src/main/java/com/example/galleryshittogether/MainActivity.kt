// MainActivity.kt
package com.example.galleryshittogether

import android.Manifest
import android.R
import android.app.Activity
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import java.lang.Exception
import kotlin.concurrent.thread

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.Serializable

import kotlinx.serialization.*
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.*
import kotlinx.serialization.encoding.*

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
    val isCustom: Boolean = false
)

//@Serializable // <-- GalleryFolder помечен
data class Photo(
    @Serializable(with = UriSerializer::class) // Используем наш сериализатор
    val photos: Uri,

    // новые поля
    val reznet_embending: R.integer? = null,
    val facenet_embending: R.integer? = null // эмбендинг лица у фотки может быть нулом, не все фотки это лица

)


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
//            val foldersToShow = systemFolders + userFolders
            val foldersToShow = userFolders

            AppContent(
                foldersToShow = foldersToShow
                , viewModel = viewModel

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
    viewModel: GalleryViewModel,
    foldersToShow: List<GalleryFolder>
) {
//    val systemFolders = remember { mutableStateListOf<GalleryFolder>() } // системные папки
//    val userFolders by viewModel.folders.collectAsState()
//    val foldersToShow = systemFolders + userFolders

    var selectedFolder by remember { mutableStateOf<GalleryFolder?>(null) }
    var folderToEdit by remember { mutableStateOf<GalleryFolder?>(null) }
    var folderToDelete by remember { mutableStateOf<GalleryFolder?>(null) }
    var showDialog by remember { mutableStateOf(false) }

    val onBackDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val onBack = {
        onBackDispatcher?.onBackPressed() ?: run { selectedFolder = null }
    }

    Scaffold(
//        topBar = {
//            TopAppBar(
//                title = { Text("Gallery") },
//                actions = {
//                    IconButton(onClick = { showDialog = true }) {
//                        Icon(Icons.Default.Add, contentDescription = "Add folder")
//                    }
//                }
//            )
//        }
    ) { padding ->
        Box(Modifier.padding(padding)) {
            when {
                selectedFolder != null -> {
                    BackHandler {
                        selectedFolder = null
                    }
                    PhotosScreen(
                        folder = selectedFolder!!,
                        onBack = { selectedFolder = null },
                        viewModel = viewModel
                    )
                }

                foldersToShow.isEmpty() -> LoadingScreen()

                else -> GalleryFoldersGrid(
                    folders = foldersToShow,
                    onFolderClick = { selectedFolder = it },
                    onFolderLongClick = { folderToEdit = it },
                    onAddFolder = { showDialog = true }
                )
            }
        }
    }

    // Универсальный диалог создания/редактирования
    if (showDialog || folderToEdit != null) {
        FolderDialog(
            folder = folderToEdit,
            onDismiss = {
                showDialog = false
                folderToEdit = null
            },
            onConfirm = { folder ->
                if (folderToEdit != null) {
                    viewModel.updateFolder(folderToEdit!!, folder)
                } else {
                    viewModel.addCustomFolder(folder)
                }
                showDialog = false
                folderToEdit = null
            }
        )
    }

    // Диалог удаления
    folderToDelete?.let { folder ->
        ShowDeleteConfirmation(
            folder = folder,
            onConfirm = {
                viewModel.deleteFolder(folder)
                folderToDelete = null
            },
            onDismiss = { folderToDelete = null }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GalleryFoldersGrid(
    folders: List<GalleryFolder>,
    onFolderClick: (GalleryFolder) -> Unit,
    onFolderLongClick: (GalleryFolder) -> Unit,
    onAddFolder: () -> Unit

) {
    val spacing: Dp = 8.dp

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Gallery") }
                ,
                actions = {
                    IconButton(onClick = onAddFolder) {
                        Icon(Icons.Default.Add, contentDescription = "Add folder")
                    }
                }
            )
        }
    ) { padding ->
        Box(Modifier.padding(padding)) {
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
                            .combinedClickable(
                                onClick = { onFolderClick(folder) },
                                onLongClick = { onFolderLongClick(folder) }
                            )
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.LightGray)
                        ) {
                            if (folder.previewUri == Uri.EMPTY) {
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center
                                ) { Text(folder.name) }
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
                            Text(
                                folder.name,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1
                            )
                            Text(
                                "${folder.count}",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.Gray
                            )
                        }
                    }
                }
            }
        }
    }
}



@Composable
fun LoadingScreen() {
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
}

@Composable
fun showEditFolderDialog(
    folder: GalleryFolder,
    onDismiss: () -> Unit = {},
    onConfirm: (GalleryFolder) -> Unit
) {
    var name by remember { mutableStateOf(folder.name) }
    var description by remember { mutableStateOf(folder.description) }
    var autoByImage by remember { mutableStateOf(folder.autoByImage) }
    var autoByDescription by remember { mutableStateOf(folder.autoByDescription) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Свойства папки") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Название") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Описание") },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                val autoEnabled = autoByImage || autoByDescription
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = autoEnabled, onCheckedChange = null)
                    Text("Автодобавлять в папку фотографии, похожие по:")
                }
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp)) {
                    Checkbox(
                        checked = autoByImage,
                        onCheckedChange = { autoByImage = it }
                    )
                    Text("Изображению")
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp)) {
                    Checkbox(
                        checked = autoByDescription,
                        onCheckedChange = { autoByDescription = it }
                    )
                    Text("Текста описания папки")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onConfirm(folder.copy(
                    name = name,
                    description = description,
                    autoByImage = autoByImage,
                    autoByDescription = autoByDescription
                ))
            }) {
                Text("Сохранить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Отмена") }
        }
    )
}

//@Composable
//fun showFolderOptionsDialog(folder: GalleryFolder, onDismiss: () -> Unit, onDelete: @Composable () -> Unit, onEdit: @Composable () -> Unit) {
//    AlertDialog(
//        onDismissRequest = onDismiss,
//        title = { Text(folder.name) },
//        text = {
//            Column {
//                Text("Выберите действие:")
//                Spacer(Modifier.height(12.dp))
//                Button(onClick = onDelete as () -> Unit, modifier = Modifier.fillMaxWidth()) {
//                    Text("Удалить папку")
//                }
//                Spacer(Modifier.height(8.dp))
//                Button(onClick = onEdit as () -> Unit, modifier = Modifier.fillMaxWidth()) {
//                    Text("Свойства папки")
//                }
//            }
//        },
//        confirmButton = {},
//        dismissButton = {
//            TextButton(onClick = onDismiss) { Text("Отмена") }
//        }
//    )
//}

@Composable
fun ShowDeleteConfirmation(folder: GalleryFolder, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Удалить папку?") },
        text = { Text("Фотографии останутся, но папка будет удалена.") },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text("Удалить") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Отмена") }
        }
    )
}

@Composable
fun editFolderDialog(folder: GalleryFolder, onDismiss: () -> Unit, onSave: (GalleryFolder) -> Unit) {
    var name by remember { mutableStateOf(folder.name) }
    var description by remember { mutableStateOf(folder.description) }
    var autoByImage by remember { mutableStateOf(folder.autoByImage) }
    var autoByDescription by remember { mutableStateOf(folder.autoByDescription) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Свойства папки") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Название папки") },
                    singleLine = true
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Описание") },
                    singleLine = false,
                    modifier = Modifier.height(80.dp)
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val autoEnabled = autoByImage || autoByDescription
                    Checkbox(checked = autoEnabled, onCheckedChange = null)
                    Text("Автодобавлять по:")
                }
                Row(modifier = Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = autoByImage, onCheckedChange = { autoByImage = it })
                    Text("Изображению")
                }
                Row(modifier = Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = autoByDescription, onCheckedChange = { autoByDescription = it })
                    Text("Текста описания")
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(folder.copy(
                    name = name,
                    description = description,
                    autoByImage = autoByImage,
                    autoByDescription = autoByDescription
                ))
            }) { Text("Сохранить") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Отмена") }
        }
    )
}



@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotosScreen(
    folder: GalleryFolder,
    onBack: () -> Unit,
    viewModel: GalleryViewModel

) {
    val context = LocalContext.current

    var menuExpanded by remember { mutableStateOf(false) }
    var showEditDialog by remember { mutableStateOf(false) }


    var selectionMode by remember { mutableStateOf(false) }
    val selectedUris = remember { mutableStateListOf<Uri>() }

    val currentFolder by viewModel.folders.collectAsState()
    val folderState = currentFolder.first { it.name == folder.name } // или по id


    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    if (selectionMode) {
                        Text("${selectedUris.size} выбрано")
                    } else {
                        Text(folder.name)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (selectionMode) {
                            selectionMode = false
                            selectedUris.clear()
                        } else {
                            onBack()
                        }
                    }) {
                        Icon(
                            imageVector = if (selectionMode) Icons.Default.Close else Icons.Default.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                },
                actions = {
                    if (selectionMode) {
                        IconButton(onClick = {
                            // заглушка для шаринга
                            // sharePhotos(context, selectedUris)
                        }) {
                            Icon(Icons.Default.Share, contentDescription = "Share")
                        }
                        IconButton(onClick = {
                            // заглушка для удаления
                            viewModel.deleteFromFolder(folder, selectedUris.toList())
                            selectionMode = false
                            selectedUris.clear()
                        }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete")
                        }
                    }

                    // Показываем кнопки только для пользовательской папки
                    if (folder.isCustom) {
                        Box {
                            IconButton(onClick = { menuExpanded = true }) {
                                Icon(Icons.Default.MoreVert, contentDescription = "Menu")
                            }
                            DropdownMenu(
                                expanded = menuExpanded,
                                onDismissRequest = { menuExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Автодобавление фото") },
                                    onClick = {
                                        menuExpanded = false
//                                        showEditDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Редактировать папку") },
                                    onClick = {
                                        menuExpanded = false
                                        showEditDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Удалить из папки") },
                                    onClick = {
                                        menuExpanded = false
                                        viewModel.deleteFromFolder(folder, selectedUris.toList())
                                        selectionMode = false
                                        selectedUris.clear()

//                                        showEditDialog = true
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text("Удалить папку") },
                                    onClick = {
                                        menuExpanded = false
                                        viewModel.deleteFolder(folder)
                                        onBack() // возвращаемся назад
                                    }
                                )
                            }
                        }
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
            items(folderState.photos) { uri ->
                val isSelected = uri in selectedUris

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .combinedClickable(
                            onClick = {
                                if (selectionMode) {
                                    if (isSelected) selectedUris.remove(uri)
                                    else selectedUris.add(uri)

                                    if (selectedUris.isEmpty()) {
                                        selectionMode = false
                                    }
                                } else {
                                    // Обычное открытие фотки (пока заглушка)
                                }
                            },
                            onLongClick = {
                                if (!selectionMode) {
                                    selectionMode = true
                                    selectedUris.add(uri)
                                }
                            }
                        )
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

                    if (selectionMode) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(4.dp)
                                .size(24.dp)
                                .background(Color.White, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = "Selected",
                                    tint = Color.Blue,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    if (showEditDialog) {
        showEditFolderDialog(
            folder = folder,
            onConfirm = { updated -> viewModel.updateFolder(folder, updated) },
            onDismiss = { showEditDialog = false }
        )
    }
}


@Composable
fun FolderDialog(
    folder: GalleryFolder? = null, // null = создание, иначе редактирование
    onDismiss: () -> Unit,
    onConfirm: (GalleryFolder) -> Unit
) {
    val context = LocalContext.current

    var name by remember { mutableStateOf(folder?.name ?: "") }
    var description by remember { mutableStateOf(folder?.description ?: "") }
    var autoByImage by remember { mutableStateOf(folder?.autoByImage ?: true) }
    var autoByDescription by remember { mutableStateOf(folder?.autoByDescription ?: false) }
    var selectedUris by remember { mutableStateOf(folder?.photos ?: emptyList<Uri>()) }

    // Лаунчер выбора фото
    val pickLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (!uris.isNullOrEmpty()) {
            val act = context as? Activity
            act?.let {
                uris.forEach { u ->
                    try {
                        it.contentResolver.takePersistableUriPermission(
                            u,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    } catch (_: Exception) { }
                }
            }
            selectedUris = uris
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (folder == null) "Создать папку" else "Редактировать папку") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Название папки") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Описание") },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))

                val autoEnabled = autoByImage || autoByDescription
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = autoEnabled, onCheckedChange = null)
                    Text("Автодобавлять по:")
                }
                Row(modifier = Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = autoByImage, onCheckedChange = { autoByImage = it })
                    Text("Изображению")
                }
                Row(modifier = Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = autoByDescription, onCheckedChange = { autoByDescription = it })
                    Text("Текста описания")
                }

                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { pickLauncher.launch(arrayOf("image/*")) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (selectedUris.isEmpty()) "Выбрать фотографии" else "${selectedUris.size} фото выбрано")
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (name.isBlank() || selectedUris.isEmpty()) return@TextButton
                    val newFolder = GalleryFolder(
                        name = name,
                        previewUri = selectedUris.first(),
                        count = selectedUris.size,
                        latestDate = System.currentTimeMillis(),
                        photos = selectedUris,
                        description = description,
                        autoByImage = autoByImage,
                        autoByDescription = autoByDescription,
                        isCustom = true
                    )
                    onConfirm(newFolder)
                    onDismiss()
                }
            ) {
                Text(if (folder == null) "Создать" else "Сохранить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Отмена") }
        }
    )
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


class GalleryViewModel(
    private val dataStoreManager: DataStoreManager
) : ViewModel() {

    // состояние — список папок
    private val _folders = MutableStateFlow<List<GalleryFolder>>(emptyList())
    val folders: StateFlow<List<GalleryFolder>> = _folders.asStateFlow()

    // Тут можно хранить выделенные фотки
    private val _selectedUris = mutableStateListOf<Uri>()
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
        if (_selectedUris.contains(uri)) {
            _selectedUris.remove(uri)
        } else {
            _selectedUris.add(uri)
        }
    }

    fun clearSelection() {
        _selectedUris.clear()
    }

    // Удаление из папки (например, просто убираем из списка в UI)
    fun deleteFromFolder(folder: GalleryFolder, uris: List<Uri>) {
        val updatedPhotos = folder.photos.filterNot { it in uris }

        val newPreview = if (updatedPhotos.isNotEmpty()) {
            updatedPhotos.first() // or last, or random
        } else {
            Uri.parse("android.resource://com.example.galleryshittogether/drawable/placeholder")
        }

        val updatedFolder = folder.copy(
            photos = updatedPhotos,
            count = folder.count - uris.size,
            previewUri = newPreview
        )

        val updatedList = _folders.value.map { if (it == folder) updatedFolder else it }

        viewModelScope.launch {
            dataStoreManager.saveFolders(updatedList) // 💾 сохраняем в DataStore
            _folders.value = updatedList
        }

        clearSelection()
    }

    fun addToFolder(folder: GalleryFolder, newPhotos: List<Uri>): GalleryFolder {
        return folder.copy(
            photos = folder.photos + newPhotos // объединяем списки
        )
    }

    // Удаление с устройства (пока заглушка)
    fun deleteFromDevice(uris: List<Uri>) {
        // TODO: реализовать через ContentResolver
        println("Удаляем с устройства: $uris")
        clearSelection()
    }

    // Шеринг (пока заглушка)
    fun sharePhotos(uris: List<Uri>) {
        // TODO: реализовать через Intent.ACTION_SEND
        println("Шерим: $uris")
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

//    fun updateFolder(updated: GalleryFolder) {
//        _folders.value = _folders.value.map { folder ->
//            if (folder.path == updated.path) updated else folder
//        }
//    }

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
