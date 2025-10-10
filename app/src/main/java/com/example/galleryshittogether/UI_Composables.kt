package com.example.galleryshittogether

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.view.ViewGroup
import android.widget.ImageView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.rememberAsyncImagePainter
import com.bumptech.glide.Glide
import com.bumptech.glide.signature.ObjectKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.io.File
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share

import android.util.Log

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppContent(
    viewModel: GalleryViewModel,
    foldersToShow: List<GalleryFolder>
) {
    var selectedFolder by remember { mutableStateOf<GalleryFolder?>(null) }
    var folderToEdit by remember { mutableStateOf<GalleryFolder?>(null) }
    var folderToDelete by remember { mutableStateOf<GalleryFolder?>(null) }
    var showDialog by remember { mutableStateOf(false) }

    val onBackDispatcher = LocalContext.current as? Activity
    val onBack = {
        onBackDispatcher?.onBackPressed()
    }

    Scaffold {
        val padding = it
        Box(Modifier.padding(padding)) {
            when {
                selectedFolder != null -> {
                    PhotosScreen(folder = selectedFolder!!, onBack = { selectedFolder = null }, viewModel = viewModel)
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
                title = { Text("Gallery") },
                actions = {
                    IconButton(onClick = onAddFolder) { Icon(Icons.Default.Add, contentDescription = "Add folder") }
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
                                            .signature(ObjectKey(System.currentTimeMillis()))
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
                            Text(folder.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                            Text("${folder.count}", style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                        }
                    }
                }
            }
        }
    }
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

    var selectedPhoto by remember { mutableStateOf<Uri?>(null) }

    val currentFolder by viewModel.folders.collectAsState()
    val folderState = currentFolder.first { it.name == folder.name }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { if (selectionMode) Text("${selectedUris.size} выбрано") else Text(folder.name) },
                navigationIcon = {
                    IconButton(onClick = {
                        if (selectionMode) { selectionMode = false; selectedUris.clear() } else onBack()
                    }) {
                        Icon(imageVector = if (selectionMode) Icons.Default.Close else Icons.Default.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    if (selectionMode) {
                        IconButton(onClick = { /* share */ }) { Icon(Icons.Default.Share, contentDescription = "Share") }
                        IconButton(onClick = {
                            viewModel.deleteFromFolder(folder, selectedUris.toList())
                            selectionMode = false
                            selectedUris.clear()
                        }) { Icon(Icons.Default.Delete, contentDescription = "Delete") }
                    }

                    if (folder.isCustom) {
                        Box {
                            IconButton(onClick = { menuExpanded = true }) { Icon(Icons.Default.MoreVert, contentDescription = "Menu") }
                            DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                                DropdownMenuItem(text = { Text("Автодобавление фото") }, onClick = { menuExpanded = false })
                                DropdownMenuItem(text = { Text("Редактировать папку") }, onClick = { menuExpanded = false; showEditDialog = true })
                                DropdownMenuItem(text = { Text("Удалить папку") }, onClick = { menuExpanded = false; viewModel.deleteFolder(folder); onBack() })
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
                                    if (isSelected) selectedUris.remove(uri) else selectedUris.add(uri)
                                    if (selectedUris.isEmpty()) selectionMode = false
                                } else selectedPhoto = uri
                            },
                            onLongClick = {
                                if (!selectionMode) { selectionMode = true; selectedUris.add(uri) }
                            }
                        )
                ) {
                    AndroidView(
                        factory = { ctx -> ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT) } },
                        update = { imageView ->
                            Glide.with(context).load(uri).thumbnail(0.1f).placeholder(ColorDrawable(Color.LightGray.toArgb())).centerCrop().into(imageView)
                        },
                        modifier = Modifier.fillMaxSize()
                    )

                    if (selectionMode) {
                        Box(modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(24.dp).background(Color.White, CircleShape), contentAlignment = Alignment.Center) {
                            if (isSelected) Icon(imageVector = Icons.Default.Check, contentDescription = "Selected", tint = Color.Blue, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }

    if (showEditDialog) {
        showEditFolderDialog(folder = folder, onConfirm = { updated -> viewModel.updateFolder(folder, updated) }, onDismiss = { showEditDialog = false })
    }

    selectedPhoto?.let { uri ->
        PhotoDetailScreen(uri = uri, onClose = { selectedPhoto = null }, viewModel = viewModel)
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
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Название") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = description, onValueChange = { description = it }, label = { Text("Описание") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                val autoEnabled = autoByImage || autoByDescription
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(checked = autoEnabled, onCheckedChange = null); Text("Автодобавлять в папку фотографии, похожие по:") }
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp)) { Checkbox(checked = autoByImage, onCheckedChange = { autoByImage = it }); Text("Изображению") }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp)) { Checkbox(checked = autoByDescription, onCheckedChange = { autoByDescription = it }); Text("Текста описания папки") }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(folder.copy(name = name, description = description, autoByImage = autoByImage, autoByDescription = autoByDescription)) }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}

@Composable
fun ShowDeleteConfirmation(folder: GalleryFolder, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Удалить папку?") },
        text = { Text("Фотографии останутся, но папка будет удалена.") },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Удалить") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}

@Composable
fun FolderDialog(
    folder: GalleryFolder? = null,
    onDismiss: () -> Unit,
    onConfirm: (GalleryFolder) -> Unit
) {
    val context = LocalContext.current

    var name by remember { mutableStateOf(folder?.name ?: "") }
    var description by remember { mutableStateOf(folder?.description ?: "") }
    var autoByImage by remember { mutableStateOf(folder?.autoByImage ?: true) }
    var autoByDescription by remember { mutableStateOf(folder?.autoByDescription ?: false) }
    var selectedUris by remember { mutableStateOf(folder?.photos ?: emptyList<Uri>()) }

    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (!uris.isNullOrEmpty()) {
            val act = context as? Activity
            act?.let {
                uris.forEach { u -> try { it.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {} }
            }
            selectedUris = uris
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (folder == null) "Создать папку" else "Редактировать папку") },
        text = {
            Column {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Название папки") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = description, onValueChange = { description = it }, label = { Text("Описание") }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(8.dp))
                val autoEnabled = autoByImage || autoByDescription
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(checked = autoEnabled, onCheckedChange = null); Text("Автодобавлять по:") }
                Row(modifier = Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) { Checkbox(checked = autoByImage, onCheckedChange = { autoByImage = it }); Text("Изображению") }
                Row(modifier = Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) { Checkbox(checked = autoByDescription, onCheckedChange = { autoByDescription = it }); Text("Текста описания") }
                Spacer(Modifier.height(8.dp))
                Button(onClick = { pickLauncher.launch(arrayOf("image/*")) }, modifier = Modifier.fillMaxWidth()) { Text(if (selectedUris.isEmpty()) "Выбрать фотографии" else "${selectedUris.size} фото выбрано") }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (name.isBlank() || selectedUris.isEmpty()) return@TextButton
                val newFolder = GalleryFolder(name = name, previewUri = selectedUris.first(), count = selectedUris.size, latestDate = System.currentTimeMillis(), photos = selectedUris, description = description, autoByImage = autoByImage, autoByDescription = autoByDescription, isCustom = true)
                onConfirm(newFolder)
                onDismiss()
            }) { Text(if (folder == null) "Создать" else "Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}




@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoDetailScreen(
    uri: Uri,
    onClose: () -> Unit,
    viewModel: GalleryViewModel
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var similarPhotos by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(uri) {
        loading = true
        errorMsg = null
        similarPhotos = emptyList()

        withContext(Dispatchers.IO) {
            try {
                val bmp = Glide.with(context).asBitmap().load(uri).submit(512,512).get()
                withContext(Dispatchers.Main) { bitmap = bmp }
                val provider = EmbeddingProvider.get()
                val emb = provider.extractEmbedding(bmp)

                // ищем похожие
                val top = viewModel.run {
                    // вызываем suspend через coroutine
                    withContext(Dispatchers.IO) { // выполняем поиск в IO
                        val res = embeddingRepository.findSimilar(emb, uri.toString(), topK = 10)
                        res
                    }
                }
                Log.e("hui", "в базе ${top.size} записей")

                withContext(Dispatchers.Main) {
                    similarPhotos = top.mapNotNull { try { Uri.parse(it.first) } catch (_: Exception) { null } }
                    loading = false
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    errorMsg = e.message ?: "Ошибка"
                    loading = false
                }
            }
        }
    }

    Scaffold(topBar = { TopAppBar(title = { Text("Фото") }, navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.Default.ArrowBack, contentDescription = "Назад") } }) }) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            Box(modifier = Modifier.fillMaxWidth().aspectRatio(1f).background(Color.Black), contentAlignment = Alignment.Center) {
                bitmap?.let {
                    Image(bitmap = it.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
            }
            Spacer(Modifier.height(8.dp))
            if (loading) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator(); Spacer(Modifier.width(8.dp)); Text("Ищем похожие...") }
            } else if (errorMsg != null) {
                Text("Ошибка: $errorMsg", color = Color.Red, modifier = Modifier.padding(8.dp))
            } else {
                if (similarPhotos.isEmpty()) Text("Похожие не найдены", modifier = Modifier.padding(8.dp)) else {
                    Text("Похожие фото:", modifier = Modifier.padding(start = 12.dp, top = 8.dp))
                    LazyVerticalGrid(columns = GridCells.Fixed(3), modifier = Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        items(similarPhotos) { sUri ->
                            Box(modifier = Modifier.aspectRatio(1f).clip(RoundedCornerShape(8.dp))) {
                                Image(painter = rememberAsyncImagePainter(sUri), contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SimilarPhotoCard(uri: Uri, score: Float, onClick: () -> Unit) {
    val context = LocalContext.current
    var bmp by remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(uri) {
        withContext(Dispatchers.IO) {
            try {
                val fetched = Glide.with(context).asBitmap().load(uri).submit(200,200).get()
                withContext(Dispatchers.Main) { bmp = fetched }
            } catch (e: Exception) { }
        }
    }

    Card(modifier = Modifier.size(120.dp).clickable(onClick = onClick), elevation = CardDefaults.cardElevation(4.dp)) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            bmp?.let { Image(bitmap = it.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize()) } ?: Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant))
            Box(modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)).padding(2.dp), contentAlignment = Alignment.Center) {
                Text(text = String.format("%.3f", score), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}
