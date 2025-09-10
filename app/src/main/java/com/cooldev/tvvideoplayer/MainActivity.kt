package com.cooldev.tvvideoplayer

import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.util.Log
import android.view.SurfaceView
import android.media.MediaPlayer
import android.view.Surface
import android.view.SurfaceHolder
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import com.cooldev.tvvideoplayer.ui.theme.TVVideoPlayerTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class VideoInfo(
    val name: String,
    val folderUri: Uri
)

class MainActivity : ComponentActivity() {

    private lateinit var folderPickerLauncher: ActivityResultLauncher<Uri?>

    // Use Compose-style state holders
    private val selectedFolderUriState = mutableStateOf<Uri?>(null)
    private val videoNamesState = mutableStateOf<List<String>>(emptyList())
    private val currentVideoState = mutableStateOf<VideoInfo?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.d("MainActivity", "onCreate called")

        folderPickerLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
            Log.d("FolderPicker", "ActivityResult callback triggered. URI: $uri")
            if (uri != null) {
                Log.d("FolderPicker", "SUCCESS: Selected folder URI: $uri")
                // Update Compose state directly
                selectedFolderUriState.value = uri
                Log.d("FolderPicker", "Compose state updated with URI")
                CoroutineScope(Dispatchers.Main).launch {
                    Log.d("VideoLoader", "Starting to load videos for URI: $uri")
                    val videos = withContext(Dispatchers.IO) {
                        loadVideoList(this@MainActivity, uri)
                    }
                    Log.d("VideoLoader", "Finished loading videos. Count: ${videos.size}. Videos: $videos")
                    // Update Compose state directly
                    videoNamesState.value = videos
                    Log.d("VideoLoader", "Compose state updated with video list")
                }
            } else {
                Log.d("FolderPicker", "CANCELLED: Folder selection was cancelled.")
                // Reset Compose state
                selectedFolderUriState.value = null
                videoNamesState.value = emptyList()
            }
        }

        setContent {
            TVVideoPlayerTheme {
                Log.d("Compose", "setContent block is composing...")

                // Read state values
                val selectedFolderUri = selectedFolderUriState.value
                val videoNames = videoNamesState.value
                val currentVideo = currentVideoState.value // Read current video state

                Log.d("Compose", "Current state - selectedFolderUri: $selectedFolderUri, videoNames count: ${videoNames.size}")

                // Determine which screen to show based on state
                when {
                    currentVideo != null -> {
                        Log.d("Compose", "Displaying VideoPlayerScreen for: ${currentVideo.name}")
                        VideoPlayerScreen(
                            videoInfo = currentVideo,
                            context = this@MainActivity,
                            onBackClick = {
                                Log.d("Navigation", "Back from video player")
                                currentVideoState.value = null
                            }
                        )
                    }
                    selectedFolderUri != null -> {
                        Log.d("Compose", "Displaying VideoListScreen")
                        val context = LocalContext.current
                        VideoListScreen(
                            folderName = getFolderDisplayName(context, selectedFolderUri),
                            videoNames = videoNames,
                            onBackClick = {
                                Log.d("Navigation", "Back button clicked")
                                // Reset Compose state
                                selectedFolderUriState.value = null
                                videoNamesState.value = emptyList()
                            },
                            onVideoClick = { videoName ->
                                Log.d("Navigation", "Video clicked: $videoName")
                                // Navigate to video player screen
                                currentVideoState.value = VideoInfo(videoName, selectedFolderUri)
                            }
                        )
                    }
                    else -> {
                        Log.d("Compose", "Displaying FolderSelectionScreen")
                        FolderSelectionScreen(
                            onFolderSelectClick = {
                                Log.d("FolderPicker", "Folder selection button clicked, launching picker...")
                                folderPickerLauncher.launch(null)
                            }
                        )
                    }
                }
            }
        }
    }

    private fun getFolderDisplayName(context: android.content.Context, folderUri: Uri): String {
        return try {
            // Try to get a user-friendly name, fallback to path segment
            val pathSegment = folderUri.lastPathSegment ?: "Unknown Folder"
            if (pathSegment.contains(":")) {
                // For paths like "primary:Schand Test", get the part after ":"
                val displayName = pathSegment.substringAfter(":")
                if (displayName.isNotBlank()) {
                    java.net.URLDecoder.decode(displayName, "UTF-8")
                } else {
                    "Unknown Folder"
                }
            } else {
                java.net.URLDecoder.decode(pathSegment, "UTF-8")
            }
        } catch (e: Exception) {
            Log.e("FolderPicker", "Error getting folder name", e)
            folderUri.lastPathSegment ?: "Unknown Folder"
        }
    }

    private suspend fun loadVideoList(context: android.content.Context, folderUri: Uri): List<String> {
        Log.d("VideoLoader", "loadVideoList called with folderUri: $folderUri")
        return withContext(Dispatchers.IO) {
            val videoList = mutableListOf<String>()
            try {
                // Correct way to build children URI for a tree URI
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(folderUri, DocumentsContract.getTreeDocumentId(folderUri))
                Log.d("VideoLoader", "Built childrenUri: $childrenUri")

                val projection = arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE
                )

                val cursor = context.contentResolver.query(childrenUri, projection, null, null, null)
                Log.d("VideoLoader", "Query returned cursor: $cursor")

                cursor?.use {
                    Log.d("VideoLoader", "Cursor count: ${it.count}")
                    val nameIndex = it.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeTypeIndex = it.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)

                    Log.d("VideoLoader", "Column indices - Name: $nameIndex, Mime: $mimeTypeIndex")

                    while (it.moveToNext()) {
                        val name = it.getString(nameIndex)
                        val mimeType = it.getString(mimeTypeIndex)

                        Log.d("VideoLoader", "Found item - Name: '$name', Mime: '$mimeType'")

                        // Check if the file is a video based on MIME type or extension
                        val isVideo = mimeType?.startsWith("video/") == true ||
                                (name?.substringAfterLast('.', "").orEmpty().lowercase() in listOf("mp4", "avi", "mkv", "mov", "wmv", "flv", "webm", "m4v", "3gp", "3g2"))

                        if (isVideo) {
                            Log.d("VideoLoader", "Adding video: $name")
                            // Only add if name is not null
                            name?.let { videoName -> videoList.add(videoName) }
                        } else {
                            Log.d("VideoLoader", "Skipping non-video: $name (mime: $mimeType)")
                        }
                    }
                }
                Log.d("VideoLoader", "Final video list: $videoList")
            } catch (e: Exception) {
                Log.e("VideoLoader", "Error loading video list", e)
            }
            videoList
        }
    }

    private suspend fun getVideoUri(context: android.content.Context, folderUri: Uri, videoName: String): Uri? {
        return withContext(Dispatchers.IO) {
            try {
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(folderUri, DocumentsContract.getTreeDocumentId(folderUri))

                val projection = arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME
                )

                val cursor = context.contentResolver.query(childrenUri, projection, null, null, null)
                cursor?.use {
                    val nameIndex = it.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val documentIdIndex = it.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)

                    while (it.moveToNext()) {
                        val name = it.getString(nameIndex)
                        if (name == videoName) {
                            val documentId = it.getString(documentIdIndex)
                            return@withContext DocumentsContract.buildDocumentUriUsingTree(folderUri, documentId)
                        }
                    }
                }
                null
            } catch (e: Exception) {
                Log.e("VideoPlayer", "Error getting video URI", e)
                null
            }
        }
    }

    fun playVideo(context: android.content.Context, videoInfo: VideoInfo, surface: Surface, onPlayerReady: (MediaPlayer) -> Unit) {
        CoroutineScope(Dispatchers.Main).launch {
            try {
                val videoUri = getVideoUri(context, videoInfo.folderUri, videoInfo.name)
                if (videoUri != null) {
                    val player = MediaPlayer().apply {
                        setDataSource(context, videoUri)
                        setSurface(surface)
                        prepareAsync()

                        setOnPreparedListener {
                            Log.d("VideoPlayer", "MediaPlayer prepared, starting playback")
                            start()
                            onPlayerReady(this)
                        }

                        setOnErrorListener { mp, what, extra ->
                            Log.e("VideoPlayer", "MediaPlayer error: what=$what, extra=$extra")
                            false
                        }

                        setOnCompletionListener {
                            Log.d("VideoPlayer", "Video playback completed")
                        }
                    }
                } else {
                    Log.e("VideoPlayer", "Could not find URI for video: ${videoInfo.name}")
                }
            } catch (e: Exception) {
                Log.e("VideoPlayer", "Error playing video: ${videoInfo.name}", e)
            }
        }
    }
}

@Composable
fun FolderSelectionScreen(
    onFolderSelectClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Button(
            onClick = onFolderSelectClick
        ) {
            Text("Select Video Folder")
        }
    }
}

@Composable
fun VideoListScreen(
    folderName: String,
    videoNames: List<String>,
    onBackClick: () -> Unit,
    onVideoClick: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text(text = "Videos in: $folderName", modifier = Modifier.padding(bottom = 8.dp))
        Button(onClick = onBackClick, modifier = Modifier.padding(bottom = 8.dp)) {
            Text("Back to Folder Selection")
        }
        LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
            items(videoNames) { videoName ->
                // Make each video item clickable
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .clickable { onVideoClick(videoName) }, // Handle click
                    colors = CardDefaults.colors(
                        containerColor = Color.DarkGray
                    ),
                    onClick = { onVideoClick(videoName) } // Add onClick parameter
                ) {
                    Text(
                        text = videoName,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        color = Color.White
                    )
                }
            }
        }
    }
}

@Composable
fun VideoPlayerScreen(
    videoInfo: VideoInfo,
    context: android.content.Context,
    onBackClick: () -> Unit
) {
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var surface by remember { mutableStateOf<Surface?>(null) }
    var isPlaying by remember { mutableStateOf(false) }

    // Clean up when composable leaves composition
    DisposableEffect(Unit) {
        onDispose {
            mediaPlayer?.release()
            surface?.release()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text(text = "Playing: ${videoInfo.name}", modifier = Modifier.padding(bottom = 8.dp))
        Button(onClick = onBackClick, modifier = Modifier.padding(bottom = 8.dp)) {
            Text("Back to Video List")
        }

        // Video player surface
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f) // Standard video aspect ratio
                .weight(1f)
        ) {
            AndroidView(
                factory = { ctx ->
                    SurfaceView(ctx).apply {
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )

                        // Set up surface callback
                        holder.addCallback(object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) {
                                Log.d("VideoPlayer", "Surface created")
                                surface = holder.surface

                                // Start playback when surface is ready
                                (context as? MainActivity)?.playVideo(context, videoInfo, holder.surface) { player ->
                                    mediaPlayer = player
                                    isPlaying = true
                                }
                            }

                            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                                Log.d("VideoPlayer", "Surface changed: ${width}x${height}")
                            }

                            override fun surfaceDestroyed(holder: SurfaceHolder) {
                                Log.d("VideoPlayer", "Surface destroyed")
                                surface = null
                                mediaPlayer?.release()
                                mediaPlayer = null
                                isPlaying = false
                            }
                        })
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
fun FolderSelectionPreview() {
    TVVideoPlayerTheme {
        FolderSelectionScreen(
            onFolderSelectClick = { /* Do nothing in preview */ }
        )
    }
}

@Preview(showBackground = true)
@Composable
fun VideoListPreview() {
    TVVideoPlayerTheme {
        VideoListScreen(
            folderName = "Sample Folder",
            videoNames = listOf("Video1.mp4", "Video2.avi", "Video3.mkv"),
            onBackClick = { /* Do nothing in preview */ },
            onVideoClick = { videoName -> /* Do nothing in preview */ }
        )
    }
}