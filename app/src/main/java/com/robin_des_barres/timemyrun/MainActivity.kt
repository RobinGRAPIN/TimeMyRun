package com.robin_des_barres.timemyrun

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaRecorder
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.IBinder
import android.provider.OpenableColumns
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.edit
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.RawResourceDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.robin_des_barres.timemyrun.ui.theme.TimeMyRunTheme
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import kotlin.random.Random

// pub :
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import androidx.compose.ui.viewinterop.AndroidView
// ouverture asynchrone de la pub
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay

private const val TAG = "MainActivity"

class MainActivity : ComponentActivity() {
    private var timerServiceState = mutableStateOf<TimerService?>(null)
    private var isBound = false
    private lateinit var sharedPreferences: SharedPreferences

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(className: ComponentName, service: IBinder) {
            val binder = service as TimerService.TimerBinder
            timerServiceState.value = binder.getService()
            isBound = true
        }

        override fun onServiceDisconnected(arg0: ComponentName) {
            timerServiceState.value = null
            isBound = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        
        sharedPreferences = getSharedPreferences("TimeMyRunPrefs", Context.MODE_PRIVATE)
        
        Intent(this, TimerService::class.java).also { intent ->
            bindService(intent, connection, Context.BIND_AUTO_CREATE)
        }
        CoroutineScope(Dispatchers.IO).launch {
            MobileAds.initialize(this@MainActivity)
        }

        setContent {
            var isDarkMode by remember { 
                mutableStateOf(sharedPreferences.getBoolean("isDarkMode", false)) 
            }
            
            LaunchedEffect(isDarkMode) {
                sharedPreferences.edit { putBoolean("isDarkMode", isDarkMode) }
            }
            
            TimeMyRunTheme(darkTheme = isDarkMode) {
                val navController = rememberNavController()
                val viewModel: TimerViewModel = viewModel()
                val timerService by timerServiceState
                
                RequestPermissions()

                // Redirect to running screen if timer is already active
                LaunchedEffect(timerService) {
                    val service = timerService
                    if (service != null) {
                        if (service.isRunning.value) {
                            navController.navigate("running") {
                                popUpTo("main") { inclusive = false }
                            }
                        }
                    }
                }

                NavHost(navController = navController, startDestination = "main") {
                    composable("main") {
                        MainScreen(
                            viewModel = viewModel,
                            isDarkMode = isDarkMode,
                            onThemeToggle = { isDarkMode = it },
                            onEditTimer = { id -> navController.navigate("edit/$id") },
                            onAddTimer = { navController.navigate("edit/-1") },
                            onRunTimer = { timer ->
                                val duration = (timer.minutes * 60 + timer.seconds) * 1000L
                                startTimerForeground(timer, duration)
                                navController.navigate("running")
                            }
                        )
                    }
                    composable(
                        "edit/{timerId}",
                        arguments = listOf(navArgument("timerId") { type = NavType.IntType })
                    ) { backStackEntry ->
                        val timerId = backStackEntry.arguments?.getInt("timerId") ?: -1
                        EditScreen(
                            timerId = timerId,
                            viewModel = viewModel,
                            onBack = { navController.popBackStack() }
                        )
                    }
                    composable("running") {
                        RunningScreen(
                            timerService = timerService,
                            onStop = {
                                timerService?.stopTimerPlayback()
                                navController.popBackStack("main", false)
                            }
                        )
                    }
                }
            }
        }
    }

    private fun startTimerForeground(timer: TimerEntity, duration: Long) {
        val intent = Intent(this, TimerService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        timerServiceState.value?.startTimer(timer.id, duration, timer.musicUri, timer.musicStartTimeMillis, timer.additionalSounds)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isBound) {
            unbindService(connection)
            isBound = false
        }
    }
}

@Composable
fun RequestPermissions() {
    val permissions = mutableListOf<String>()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        permissions.add(Manifest.permission.READ_MEDIA_AUDIO)
        permissions.add(Manifest.permission.POST_NOTIFICATIONS)
    } else {
        permissions.add(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
    permissions.add(Manifest.permission.RECORD_AUDIO)

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    LaunchedEffect(Unit) {
        launcher.launch(permissions.toTypedArray())
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: TimerViewModel,
    isDarkMode: Boolean,
    onThemeToggle: (Boolean) -> Unit,
    onEditTimer: (Int) -> Unit,
    onAddTimer: () -> Unit,
    onRunTimer: (TimerEntity) -> Unit
) {
    val timers by viewModel.allTimers.collectAsState(initial = emptyList())

    Scaffold(
        topBar = { 
            TopAppBar(
                title = { Text("TimeMyRun") },
                actions = {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 8.dp)) {
                        Icon(Icons.Default.LightMode, contentDescription = null, tint = if (!isDarkMode) MaterialTheme.colorScheme.primary else Color.Gray)
                        Switch(
                            checked = isDarkMode,
                            onCheckedChange = onThemeToggle,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                        Icon(Icons.Default.DarkMode, contentDescription = null, tint = if (isDarkMode) MaterialTheme.colorScheme.primary else Color.Gray)
                    }
                }
            ) 
        },
        bottomBar = {
            AdBanner()
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onAddTimer) {
                Icon(Icons.Default.Add, contentDescription = "Add Timer")
            }
        }
    ) { padding ->
        LazyColumn(modifier = Modifier.padding(padding)) {
            items(timers, key = { it.id }) { timer ->
                TimerCell(
                    timer = timer,
                    onEdit = { onEditTimer(timer.id) },
                    onRun = { onRunTimer(timer) },
                    onDelete = { viewModel.delete(timer) },
                    onDuplicate = { viewModel.duplicate(timer) }
                )
            }
        }
    }
}

@Composable
fun TimerCell(
    timer: TimerEntity,
    onEdit: () -> Unit,
    onRun: () -> Unit,
    onDelete: () -> Unit,
    onDuplicate: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(8.dp)
            .clickable { onEdit() }
    ) {
        Row(
            modifier = Modifier
                .padding(16.dp)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = timer.name, style = MaterialTheme.typography.titleMedium)
                Text(text = "${timer.minutes}m ${timer.seconds}s", style = MaterialTheme.typography.bodyMedium)
                if (timer.musicName != null) {
                    Text(text = timer.musicName, style = MaterialTheme.typography.bodySmall)
                }
            }
            Row {
                IconButton(onClick = onRun) {
                    Icon(Icons.Default.PlayArrow, contentDescription = "Run")
                }
                IconButton(onClick = onDuplicate) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "Duplicate")
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, UnstableApi::class)
@Composable
fun EditScreen(
    timerId: Int,
    viewModel: TimerViewModel,
    onBack: () -> Unit
) {
    var name by remember { mutableStateOf("") }
    var minutes by remember { mutableStateOf("0") }
    var seconds by remember { mutableStateOf(if (timerId == -1) "30" else "0") }
    var musicUri by remember { mutableStateOf<String?>(null) }
    var musicName by remember { mutableStateOf<String?>(null) }
    var musicStartTimeMillis by remember { mutableStateOf(0L) }
    var musicDurationMillis by remember { mutableStateOf(0L) }
    
    val additionalSounds = remember { mutableStateListOf<AdditionalSound>() }
    
    var showUnsavedChangesDialog by remember { mutableStateOf(false) }
    var showDefaultSoundsDialog by remember { mutableStateOf(false) }
    var showRecorderDialog by remember { mutableStateOf(false) }

    val timers by viewModel.allTimers.collectAsState(initial = emptyList())
    val existingTimer = timers.find { it.id == timerId }
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current

    val mainExoPlayer = remember { ExoPlayer.Builder(context).build() }
    var isMainPlaying by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isMainPlaying = playing }
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_ENDED) isMainPlaying = false }
            override fun onPlayerError(error: PlaybackException) { 
                Log.e(TAG, "Main Player Error: ${error.message}", error)
                isMainPlaying = false 
            }
        }
        mainExoPlayer.addListener(listener)
        onDispose {
            mainExoPlayer.removeListener(listener)
            mainExoPlayer.release()
        }
    }

    var isInitialized by remember { mutableStateOf(false) }
    LaunchedEffect(existingTimer) {
        if (!isInitialized && existingTimer != null) {
            name = existingTimer.name
            minutes = existingTimer.minutes.toString()
            seconds = existingTimer.seconds.toString()
            musicUri = existingTimer.musicUri
            musicName = existingTimer.musicName
            musicStartTimeMillis = existingTimer.musicStartTimeMillis
            additionalSounds.clear()
            additionalSounds.addAll(existingTimer.additionalSounds)
            existingTimer.musicUri?.let { uriString ->
                musicDurationMillis = getMusicDuration(context, Uri.parse(uriString))
            }
            isInitialized = true
        } else if (!isInitialized && timerId == -1) {
            isInitialized = true
        }
    }

    val musicPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let {
            val internalUri = copyToInternalStorage(context, it)
            if (internalUri != null) {
                musicUri = internalUri.toString()
                musicName = getFileName(context, it)
                musicDurationMillis = getMusicDuration(context, internalUri)
            }
        }
    }

    val additionalSoundPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let {
            val internalUri = copyToInternalStorage(context, it)
            if (internalUri != null) {
                val fileName = getFileName(context, it) ?: "Sound"
                additionalSounds.add(AdditionalSound(UUID.randomUUID().toString(), fileName, internalUri.toString()))
            }
        }
    }

    val currentData = TimerEntity(
        id = if (timerId == -1) 0 else timerId,
        name = name,
        minutes = minutes.toIntOrNull() ?: 0,
        seconds = seconds.toIntOrNull() ?: 0,
        musicUri = musicUri,
        musicName = musicName,
        musicStartTimeMillis = musicStartTimeMillis,
        additionalSounds = additionalSounds.toList()
    )

    val hasChanges = remember(existingTimer, name, minutes, seconds, musicUri, musicStartTimeMillis, additionalSounds.size) {
        if (existingTimer == null) {
            name.isNotEmpty() || minutes != "0" || (seconds != "30" && timerId == -1) || musicUri != null || additionalSounds.isNotEmpty()
        } else {
            existingTimer.name != name ||
            existingTimer.minutes.toString() != minutes ||
            existingTimer.seconds.toString() != seconds ||
            existingTimer.musicUri != musicUri ||
            existingTimer.musicStartTimeMillis != musicStartTimeMillis ||
            existingTimer.additionalSounds.size != additionalSounds.size
        }
    }

    fun handleBack() {
        if (hasChanges) showUnsavedChangesDialog = true else onBack()
    }

    BackHandler { handleBack() }

    if (showUnsavedChangesDialog) {
        AlertDialog(
            onDismissRequest = { showUnsavedChangesDialog = false },
            title = { Text("Unsaved Changes") },
            text = { Text("You have unsaved changes. Do you want to save before quitting?") },
            confirmButton = {
                TextButton(onClick = {
                    val timer = currentData.copy(name = name.ifEmpty { "Timer" })
                    if (timerId == -1) viewModel.insert(timer) else viewModel.update(timer)
                    showUnsavedChangesDialog = false
                    onBack()
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showUnsavedChangesDialog = false
                    onBack()
                }) { Text("Discard") }
            }
        )
    }

    if (showDefaultSoundsDialog) {
        AlertDialog(
            onDismissRequest = { showDefaultSoundsDialog = false },
            title = { Text("Default Sounds") },
            text = {
                Column {
                    listOf("s10", "end", "start").forEach { baseName ->
                        TextButton(onClick = {
                            var resId = context.resources.getIdentifier(baseName, "raw", context.packageName)
                            if (resId == 0) resId = context.resources.getIdentifier("sounds_$baseName", "raw", context.packageName)
                            
                            if (resId != 0) {
                                val uri = "android.resource://${context.packageName}/$resId"
                                Log.d(TAG, "Adding default sound: $baseName -> $uri")
                                additionalSounds.add(AdditionalSound(UUID.randomUUID().toString(), "$baseName.mp3", uri))
                            }
                            showDefaultSoundsDialog = false
                        }) { Text("$baseName.mp3") }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showDefaultSoundsDialog = false }) { Text("Close") } }
        )
    }

    if (showRecorderDialog) {
        VoiceRecorderDialog(
            onDismiss = { showRecorderDialog = false },
            onRecordingFinished = { uri, fileName ->
                additionalSounds.add(AdditionalSound(UUID.randomUUID().toString(), fileName, uri.toString()))
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (timerId == -1) "New Timer" else "Edit Timer") },
                navigationIcon = {
                    IconButton(onClick = { handleBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = {
                        CoroutineScope(Dispatchers.IO).launch {
                            try {
                                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                                val baseFileName = name.ifEmpty { "Timer" }.replace(Regex("[\\\\/:*?\"<>|]"), "_")

                                var outputFile = File(downloadsDir, "$baseFileName.wav")
                                var counter = 1
                                while (outputFile.exists()) {
                                    outputFile = File(downloadsDir, "$baseFileName ($counter).wav")
                                    counter++
                                }
                                val outputPath = outputFile.absolutePath

                                CoroutineScope(Dispatchers.Main).launch {
                                    Toast.makeText(context, "Exporting to ${outputFile.name}...", Toast.LENGTH_SHORT).show()
                                }

                                val totalDurationSec = (minutes.toIntOrNull() ?: 0) * 60 + (seconds.toIntOrNull() ?: 0)

                                exportAudioNative(
                                    context = context,
                                    outputPath = outputPath,
                                    durationSec = totalDurationSec,
                                    mainMusicUri = musicUri,
                                    mainMusicStartMs = musicStartTimeMillis,
                                    additionalSounds = additionalSounds.toList()
                                )

                                CoroutineScope(Dispatchers.Main).launch {
                                    MediaScannerConnection.scanFile(context, arrayOf(outputPath), arrayOf("audio/x-wav"), null)
                                    Toast.makeText(context, "Saved to Downloads/${outputFile.name}", Toast.LENGTH_LONG).show()
                                }
                            } catch (e: Exception) {
                                Log.e(TAG, "Audio export error", e)
                                CoroutineScope(Dispatchers.Main).launch {
                                    Toast.makeText(context, "Export failed: ${e.message}", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }) {
                        Icon(Icons.Default.Download, contentDescription = "Download")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier.padding(padding).padding(16.dp).fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            OutlinedTextField(value = name, onValueChange = { name = it },
                label = { Text("Name") },
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }
                )
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = minutes, 
                    onValueChange = { if (it.all { char -> char.isDigit() }) minutes = it }, 
                    label = { Text("Minutes") }, 
                    modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() })
                )
                OutlinedTextField(
                    value = seconds, 
                    onValueChange = { if (it.all { char -> char.isDigit() }) seconds = it }, 
                    label = { Text("Seconds") }, 
                    modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() })
                )
            }
            
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Button(onClick = { musicPickerLauncher.launch(arrayOf("audio/*")) }, modifier = Modifier.weight(1f)) {
                    Text(if (musicName == null) "Select Main Music" else musicName!!)
                }
                if (musicUri != null) {
                    IconButton(onClick = {
                        if (isMainPlaying) {
                            mainExoPlayer.stop()
                        } else {
                            try {
                                mainExoPlayer.setMediaItem(MediaItem.fromUri(Uri.parse(musicUri!!)))
                                mainExoPlayer.seekTo(musicStartTimeMillis)
                                mainExoPlayer.prepare()
                                mainExoPlayer.play()
                            } catch (e: Exception) { 
                                Log.e(TAG, "Play music failed", e)
                                isMainPlaying = false 
                            }
                        }
                    }) {
                        Icon(if (isMainPlaying) Icons.Default.Stop else Icons.Default.PlayArrow, contentDescription = "Preview Main Music")
                    }
                }
            }

            if (musicUri != null && musicDurationMillis > 0) {
                val timerDurationMillis = (minutes.toIntOrNull() ?: 0) * 60000L + (seconds.toIntOrNull() ?: 0) * 1000L
                WaveformSlider(
                    startTime = musicStartTimeMillis,
                    duration = musicDurationMillis,
                    playedDuration = timerDurationMillis,
                    onStartTimeChange = { musicStartTimeMillis = it }
                )
            }

            Text("Additional Sounds", style = MaterialTheme.typography.titleSmall)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { additionalSoundPickerLauncher.launch(arrayOf("audio/*")) }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Add, contentDescription = "Add Sound")
                }
                OutlinedButton(onClick = { showRecorderDialog = true }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Mic, contentDescription = "Record Sound")
                }
                OutlinedButton(onClick = { showDefaultSoundsDialog = true }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Timer, contentDescription = "App Library") 
                }
            }

            val timerTotalMillis = (minutes.toIntOrNull() ?: 0) * 60000L + (seconds.toIntOrNull() ?: 0) * 1000L

            LazyColumn(modifier = Modifier.weight(1f)) {
                items(additionalSounds, key = { it.id }) { sound ->
                    AdditionalSoundCard(
                        sound = sound,
                        timerDurationMillis = timerTotalMillis,
                        onDelete = { additionalSounds.removeIf { it.id == sound.id } },
                        onDuplicate = { additionalSounds.add(sound.copy(id = UUID.randomUUID().toString(), name = "${sound.name} (Copy)")) },
                        onUpdateTriggerTime = { newTime ->
                            val index = additionalSounds.indexOfFirst { it.id == sound.id }
                            if (index != -1) additionalSounds[index] = additionalSounds[index].copy(triggerTimeMillis = newTime)
                        }
                    )
                }
            }

            Button(
                onClick = {
                    val timer = currentData.copy(name = name.ifEmpty { "Timer" })
                    if (timerId == -1) viewModel.insert(timer) else viewModel.update(timer)
                    onBack()
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("Save and Quit") }
        }
    }
}

/**
 * Mixes audio tracks manually using MediaCodec/MediaExtractor and writes a WAV file.
 */
fun exportAudioNative(
    context: Context,
    outputPath: String,
    durationSec: Int,
    mainMusicUri: String?,
    mainMusicStartMs: Long,
    additionalSounds: List<AdditionalSound>
) {
    val sampleRate = 44100
    val numChannels = 2
    val totalSamples = durationSec * sampleRate
    val bufferSize = totalSamples * numChannels
    val mixedPcm = ShortArray(bufferSize)

    // 1. Decode and mix main music
    mainMusicUri?.let { uriStr ->
        decodeToPcm(context, Uri.parse(uriStr), mainMusicStartMs, durationSec.toLong() * 1000) { pcm, channels, rate ->
            mixPcm(mixedPcm, pcm, channels, rate, sampleRate, numChannels, 0, 0.6f)
        }
    }

    // 2. Decode and mix additional sounds
    additionalSounds.forEach { sound ->
        decodeToPcm(context, Uri.parse(sound.uri), 0, 10000) { pcm, channels, rate ->
            mixPcm(mixedPcm, pcm, channels, rate, sampleRate, numChannels, sound.triggerTimeMillis, 1.2f)
        }
    }

    // 3. Write WAV file
    val file = File(outputPath)
    if (file.exists()) file.delete()
    
    val raf = RandomAccessFile(file, "rw")
    writeWavHeader(raf, numChannels, sampleRate, 16, mixedPcm.size * 2)
    val byteBuffer = ByteBuffer.allocate(mixedPcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
    for (sample in mixedPcm) {
        byteBuffer.putShort(sample)
    }
    raf.write(byteBuffer.array())
    raf.close()
}

fun mixPcm(
    target: ShortArray,
    source: ShortArray,
    srcChannels: Int,
    srcRate: Int,
    targetRate: Int,
    targetChannels: Int,
    delayMs: Long,
    volume: Float
) {
    val startSample = (delayMs * targetRate / 1000).toInt()
    
    for (i in 0 until source.size / srcChannels) {
        val targetIdx = (startSample + i) * targetChannels
        if (targetIdx + targetChannels - 1 >= target.size) break
        
        for (c in 0 until targetChannels) {
            val srcSample = if (srcChannels == 1) source[i] else source[i * srcChannels + (c % srcChannels)]
            val currentTarget = target[targetIdx + c].toInt()
            val mixed = currentTarget + (srcSample * volume).toInt()
            target[targetIdx + c] = mixed.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
    }
}

fun decodeToPcm(
    context: Context,
    uri: Uri,
    startMs: Long,
    durationMs: Long,
    onPcmReady: (ShortArray, Int, Int) -> Unit
) {
    val extractor = MediaExtractor()
    try {
        if (uri.scheme == "android.resource") {
            val assetFileDescriptor = context.contentResolver.openAssetFileDescriptor(uri, "r")
            if (assetFileDescriptor != null) {
                extractor.setDataSource(assetFileDescriptor)
            }
        } else {
            extractor.setDataSource(context, uri, null)
        }

        var trackIndex = -1
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME)
            if (mime?.startsWith("audio/") == true) {
                trackIndex = i
                break
            }
        }
        if (trackIndex < 0) return

        extractor.selectTrack(trackIndex)
        val format = extractor.getTrackFormat(trackIndex)
        val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(format, null, null, 0)
        codec.start()

        val sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        
        extractor.seekTo(startMs * 1000, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

        val allPcm = mutableListOf<ShortArray>()
        var totalShorts = 0
        val info = MediaCodec.BufferInfo()
        var sawInputEOS = false
        var sawOutputEOS = false
        val maxShorts = (durationMs * sampleRate / 1000 * channels).toInt()

        while (!sawOutputEOS && totalShorts < maxShorts) {
            if (!sawInputEOS) {
                val inputIndex = codec.dequeueInputBuffer(10000)
                if (inputIndex >= 0) {
                    val inputBuffer = codec.getInputBuffer(inputIndex)!!
                    val sampleSize = extractor.readSampleData(inputBuffer, 0)
                    if (sampleSize < 0) {
                        codec.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        sawInputEOS = true
                    } else {
                        codec.queueInputBuffer(inputIndex, 0, sampleSize, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }

            val outputIndex = codec.dequeueOutputBuffer(info, 10000)
            if (outputIndex >= 0) {
                val outputBuffer = codec.getOutputBuffer(outputIndex)!!
                val chunk = ShortArray(info.size / 2)
                outputBuffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(chunk)
                allPcm.add(chunk)
                totalShorts += chunk.size
                codec.releaseOutputBuffer(outputIndex, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) sawOutputEOS = true
            }
        }

        val finalPcm = ShortArray(totalShorts)
        var offset = 0
        for (chunk in allPcm) {
            System.arraycopy(chunk, 0, finalPcm, offset, chunk.size)
            offset += chunk.size
        }
        onPcmReady(finalPcm, channels, sampleRate)

        codec.stop()
        codec.release()
    } catch (e: Exception) {
        Log.e(TAG, "Decoding failed for $uri", e)
    } finally {
        extractor.release()
    }
}

fun writeWavHeader(raf: RandomAccessFile, channels: Int, rate: Int, bitDepth: Int, dataSize: Int) {
    raf.setLength(0)
    raf.writeBytes("RIFF")
    raf.writeInt(Integer.reverseBytes(36 + dataSize))
    raf.writeBytes("WAVE")
    raf.writeBytes("fmt ")
    raf.writeInt(Integer.reverseBytes(16))
    raf.writeShort(java.lang.Short.reverseBytes(1.toShort()).toInt()) // PCM
    raf.writeShort(java.lang.Short.reverseBytes(channels.toShort()).toInt())
    raf.writeInt(Integer.reverseBytes(rate))
    raf.writeInt(Integer.reverseBytes(rate * channels * bitDepth / 8))
    raf.writeShort(java.lang.Short.reverseBytes((channels * bitDepth / 8).toShort()).toInt())
    raf.writeShort(java.lang.Short.reverseBytes(bitDepth.toShort()).toInt())
    raf.writeBytes("data")
    raf.writeInt(Integer.reverseBytes(dataSize))
}

@Composable
fun RunningScreen(timerService: TimerService?, onStop: () -> Unit) {
    val context = LocalContext.current
    val elapsedTime by timerService?.elapsedTimeMillis?.collectAsState() ?: remember { mutableStateOf(0L) }
    val duration by timerService?.durationMillis?.collectAsState() ?: remember { mutableStateOf(0L) }
    val isRunning by timerService?.isRunning?.collectAsState() ?: remember { mutableStateOf(false) }
    val isPaused by timerService?.isPaused?.collectAsState() ?: remember { mutableStateOf(false) }

    var showNotificationDialog by remember { mutableStateOf(false) }

    LaunchedEffect(isRunning) {
        if (!isRunning) onStop()
    }

    val remainingTime = maxOf(0L, duration - elapsedTime)

    BackHandler {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            showNotificationDialog = true
        } else {
            onStop()
        }
    }

    if (showNotificationDialog) {
        AlertDialog(
            onDismissRequest = { 
                showNotificationDialog = false
                onStop() 
            },
            title = { Text("Notifications Disabled") },
            text = { Text("You won't have the banner to stop the music if you leave the screen. Please enable notifications.") },
            confirmButton = {
                TextButton(onClick = {
                    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        }
                    } else {
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                        }
                    }
                    context.startActivity(intent)
                    showNotificationDialog = false
                    onStop() 
                }) { Text("Settings") }
            },
            dismissButton = {
                TextButton(onClick = { 
                    showNotificationDialog = false
                    onStop()
                }) { Text("Dismiss") }
            }
        )
    }

    Column(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(text = "Remaining", style = MaterialTheme.typography.titleMedium)
        Text(text = formatMillisMed(remainingTime), style = MaterialTheme.typography.displayLarge.copy(fontSize = 100.sp, fontWeight = FontWeight.Bold))
        Spacer(modifier = Modifier.height(24.dp))
        Text(text = "Elapsed: ${formatMillisMed(elapsedTime)}", style = MaterialTheme.typography.titleLarge)
        Spacer(modifier = Modifier.height(64.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Button(
                onClick = { if (isPaused) timerService?.resumeTimer() else timerService?.pauseTimer() },
                modifier = Modifier.height(64.dp).weight(1f).padding(start = 32.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) {
                Icon(if (isPaused) Icons.Default.PlayArrow else Icons.Default.Pause, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(if (isPaused) "Resume" else "Pause", fontSize = 20.sp)
            }
            Button(
                onClick = onStop, 
                modifier = Modifier.height(64.dp).weight(1f).padding(end = 32.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
            ) {
                Icon(Icons.Default.Stop, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Stop", fontSize = 20.sp)
            }
        }
    }
}

fun formatMillisMed(millis: Long): String {
    val totalSeconds = millis / 1000
    val min = totalSeconds / 60
    val sec = totalSeconds % 60
    val ds = (millis % 1000) / 100
    return "%02d:%02d.%d".format(min, sec, ds)
}

fun formatMillisShort(millis: Long): String {
    val totalSeconds = millis / 1000
    val min = totalSeconds / 60
    val sec = totalSeconds % 60
    return "%02d:%02d".format(min, sec)
}

@Composable
fun VoiceRecorderDialog(
    onDismiss: () -> Unit,
    onRecordingFinished: (Uri, String) -> Unit
) {
    val context = LocalContext.current
    var isRecording by remember { mutableStateOf(false) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordingFile by remember { mutableStateOf<File?>(null) }

    fun startRecording() {
        try {
            val file = File(context.filesDir, "recording_${System.currentTimeMillis()}.m4a")
            recordingFile = file
            val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else MediaRecorder()
            r.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
            recorder = r
            isRecording = true
        } catch (e: Exception) {
            Log.e(TAG, "Start recording failed", e)
        }
    }

    fun stopRecording() {
        try {
            recorder?.stop()
            recorder?.release()
            recorder = null
            isRecording = false
            recordingFile?.let { onRecordingFinished(Uri.fromFile(it), it.name) }
            onDismiss()
        } catch (e: Exception) {
            Log.e(TAG, "Stop recording failed", e)
            onDismiss()
        }
    }

    AlertDialog(
        onDismissRequest = {
            if (isRecording) {
                recorder?.stop()
                recorder?.release()
            }
            onDismiss()
        },
        title = { Text("Record Voice") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                Text(if (isRecording) "Recording..." else "Press button to start")
                Spacer(modifier = Modifier.height(16.dp))
                IconButton(
                    onClick = { if (isRecording) stopRecording() else startRecording() },
                    modifier = Modifier.size(80.dp)
                ) {
                    Icon(
                        if (isRecording) Icons.Default.Stop else Icons.Default.Mic,
                        contentDescription = null,
                        tint = if (isRecording) Color.Red else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        },
        confirmButton = { },
        dismissButton = { 
            TextButton(onClick = {
                if (isRecording) {
                    recorder?.stop()
                    recorder?.release()
                }
                onDismiss()
            }) { Text("Cancel") } 
        }
    )
}

@Composable
fun AdditionalSoundCard(
    sound: AdditionalSound, 
    timerDurationMillis: Long,
    onDelete: () -> Unit, 
    onDuplicate: () -> Unit,
    onUpdateTriggerTime: (Long) -> Unit
) {
    val context = LocalContext.current
    val exoPlayer = remember { ExoPlayer.Builder(context).build() }
    var isPlaying by remember { mutableStateOf(false) }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onPlaybackStateChanged(state: Int) { 
                if (state == Player.STATE_ENDED || state == Player.STATE_IDLE) isPlaying = false 
            }
            override fun onPlayerError(error: PlaybackException) { 
                Log.e(TAG, "Additional Player Error: ${error.message} for ${sound.uri}", error)
                isPlaying = false 
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(modifier = Modifier.padding(8.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(text = sound.name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                IconButton(onClick = {
                    if (isPlaying) {
                        exoPlayer.stop()
                    } else {
                        try {
                            val mediaItem = MediaItem.fromUri(Uri.parse(sound.uri))
                            exoPlayer.setMediaItem(mediaItem)
                            exoPlayer.prepare()
                            exoPlayer.play()
                        } catch (e: Exception) { 
                            Log.e(TAG, "Play sound failed: ${sound.uri}", e)
                            isPlaying = false 
                        }
                    }
                }) { Icon(if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow, contentDescription = "Play") }
                IconButton(onClick = onDuplicate) { Icon(Icons.Default.ContentCopy, contentDescription = "Duplicate") }
                IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = "Delete") }
            }
            
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Trigger at: ${formatMillis(sound.triggerTimeMillis)}", style = MaterialTheme.typography.labelSmall)
                Slider(
                    value = sound.triggerTimeMillis.toFloat(),
                    onValueChange = { onUpdateTriggerTime(it.toLong()) },
                    valueRange = 0f..maxOf(1f, timerDurationMillis.toFloat()),
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                )
            }
        }
    }
}

@Composable
fun WaveformSlider(startTime: Long, duration: Long, playedDuration: Long, onStartTimeChange: (Long) -> Unit) {
    val waveform = remember(duration) { List(50) { Random.nextFloat() } }
    
    Column(modifier = Modifier.padding(vertical = 8.dp)) {
        Text("Music Start Point: ${formatMillis(startTime)}", style = MaterialTheme.typography.labelMedium)
        Box(modifier = Modifier.fillMaxWidth().height(64.dp), contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.fillMaxWidth().fillMaxHeight()) {
                val width = size.width
                val height = size.height
                val barWidth = width / waveform.size
                
                waveform.forEachIndexed { index, intensity ->
                    val x = index * barWidth
                    val barHeight = intensity * height
                    drawRect(
                        color = Color.LightGray.copy(alpha = 0.5f),
                        topLeft = Offset(x, (height - barHeight) / 2),
                        size = Size(barWidth - 2.dp.toPx(), barHeight)
                    )
                }

                if (duration > 0) {
                    val startX = (startTime.toFloat() / duration) * width
                    val endX = ((startTime + playedDuration).toFloat() / duration) * width
                    drawRect(
                        color = Color.Blue.copy(alpha = 0.3f),
                        topLeft = Offset(startX, 0f),
                        size = Size(minOf(endX - startX, width - startX), height)
                    )
                }
            }
            Slider(
                value = startTime.toFloat(),
                onValueChange = { onStartTimeChange(it.toLong()) },
                valueRange = 0f..maxOf(1f, duration.toFloat()),
                modifier = Modifier.fillMaxWidth(),
                colors = SliderDefaults.colors(activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent)
            )
        }
    }
}

fun formatMillisLong(millis: Long): String {
    val totalSeconds = millis / 1000
    val min = totalSeconds / 60
    val sec = totalSeconds % 60
    val ms = (millis % 1000) / 10
    return "%02d:%02d.%02d".format(min, sec, ms)
}

fun formatMillis(millis: Long): String {
    val totalSeconds = millis / 1000
    val min = totalSeconds / 60
    val sec = totalSeconds % 60
    return "%d:%02d".format(min, sec)
}

fun getMusicDuration(context: Context, uri: Uri): Long {
    val retriever = MediaMetadataRetriever()
    return try {
        if (uri.scheme == "content") {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
                retriever.setDataSource(fd.fileDescriptor)
            }
        } else if (uri.scheme == "android.resource") {
            val afd = context.contentResolver.openAssetFileDescriptor(uri, "r")
            if (afd != null) {
                retriever.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
            }
        } else {
            retriever.setDataSource(context, uri)
        }
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L
    } catch (e: Exception) { 
        Log.e(TAG, "getMusicDuration failed for $uri", e)
        0L 
    } finally { retriever.release() }
}

fun getFileName(context: Context, uri: Uri): String? {
    var result: String? = null
    if (uri.scheme == "content") {
        val cursor = context.contentResolver.query(uri, null, null, null, null)
        cursor?.use {
            if (it.moveToFirst()) {
                val index = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index != -1) result = it.getString(index)
            }
        }
    }
    if (result == null) {
        result = uri.path
        val cut = result?.lastIndexOf('/') ?: -1
        if (cut != -1) result = result?.substring(cut + 1)
    }
    return result
}

fun copyToInternalStorage(context: Context, uri: Uri): Uri? {
    try {
        val fileName = "music_${System.currentTimeMillis()}"
        val file = File(context.filesDir, fileName)
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(file).use { output ->
                input.copyTo(output)
            }
        }
        return Uri.fromFile(file)
    } catch (e: Exception) {
        Log.e(TAG, "Failed to copy file to internal storage", e)
        return null
    }
}

@Composable
fun AdBanner() {
    val context = LocalContext.current
    var loadAd by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        delay(2000) // laisse l’UI respirer
        loadAd = true
    }

    if (loadAd) {
        AndroidView(
            factory = {
                AdView(context).apply {
                    setAdSize(AdSize.BANNER)
                    adUnitId = "ca-app-pub-5255904727316564/8655279086"
                    loadAd(AdRequest.Builder().build())
                }
            }
        )
    }
}
