package com.ankit.attendwise.ui.aiimport

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.ankit.attendwise.R
import com.ankit.attendwise.viewmodel.AppViewModel
import com.ankit.attendwise.viewmodel.AppViewModel.TimetableImportState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiImportScreen(navController: NavController, appViewModel: AppViewModel) {
    val state by appViewModel.timetableImport.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var localError by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) { onDispose { appViewModel.resetTimetableImport() } }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        localError = null
        scope.launch {
            when (val encoded = withContext(Dispatchers.IO) { encodeForUpload(context, uri) }) {
                is Encoded.Ok -> appViewModel.parseTimetable(encoded.mime, encoded.base64)
                is Encoded.Fail -> localError = context.getString(encoded.messageRes)
            }
        }
    }
    val pick = { picker.launch(arrayOf("image/*", "application/pdf")) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.ai_import_title)) },
                navigationIcon = {
                    IconButton(onClick = { navController.popBackStack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                }
            )
        },
        bottomBar = {
            val review = state as? TimetableImportState.Review
            if (review != null) {
                val count = review.subjects.count { it.selected && it.name.isNotBlank() }
                Surface(tonalElevation = 3.dp) {
                    Row(
                        Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        OutlinedButton(onClick = pick, modifier = Modifier.weight(1f).height(52.dp)) {
                            Text(stringResource(R.string.ai_import_try_again))
                        }
                        Button(
                            onClick = { appViewModel.applyTimetableImport() },
                            enabled = count > 0,
                            modifier = Modifier.weight(1f).height(52.dp)
                        ) { Text(stringResource(R.string.ai_import_apply, count)) }
                    }
                }
            }
        }
    ) { padding ->
        AnimatedContent(
            targetState = state,
            contentKey = { it::class },
            modifier = Modifier.padding(padding).fillMaxSize(),
            label = "ai_import"
        ) { s ->
            when (s) {
                TimetableImportState.Idle -> IntroState(localError, pick) { navController.navigate("add_subject") }
                is TimetableImportState.Failed -> IntroState(s.message, pick) { navController.navigate("add_subject") }
                TimetableImportState.Reading -> ReadingState()
                is TimetableImportState.Review -> ReviewState(s, appViewModel)
                is TimetableImportState.Done -> DoneState(s) {
                    navController.navigate("weekly_schedule") { popUpTo("ai_import") { inclusive = true } }
                }
            }
        }
    }
}

@Composable
private fun IntroState(error: String?, onPick: () -> Unit, onManual: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            Modifier.size(96.dp).clip(CircleShape).background(
                Brush.linearGradient(listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary))
            ),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Default.AutoAwesome, null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(44.dp))
        }
        Spacer(Modifier.height(24.dp))
        Text(stringResource(R.string.ai_import_headline), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.ai_import_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        if (error != null) {
            Spacer(Modifier.height(16.dp))
            Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.ErrorOutline, null, tint = MaterialTheme.colorScheme.onErrorContainer)
                    Spacer(Modifier.width(10.dp))
                    Text(error, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
                }
            }
        }
        Spacer(Modifier.height(28.dp))
        Button(onClick = onPick, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Icon(Icons.Default.UploadFile, null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.ai_import_pick))
        }
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onManual) { Text(stringResource(R.string.ai_import_manual)) }
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(R.string.ai_import_tips),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun ReadingState() {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        CircularProgressIndicator(modifier = Modifier.size(56.dp), strokeWidth = 5.dp)
        Spacer(Modifier.height(24.dp))
        Text(stringResource(R.string.ai_import_reading), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.ai_import_reading_sub),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ReviewState(state: TimetableImportState.Review, vm: AppViewModel) {
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(stringResource(R.string.ai_import_review_title), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.ai_import_review_sub),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        items(state.subjects, key = { it.key }) { subject ->
            ElevatedCard(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = subject.selected, onCheckedChange = { vm.toggleImportSubject(subject.key) })
                        OutlinedTextField(
                            value = subject.name,
                            onValueChange = { vm.renameImportSubject(subject.key, it.take(60)) },
                            singleLine = true,
                            enabled = subject.selected,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (subject.selected) {
                        Spacer(Modifier.height(8.dp))
                        subject.sessions.forEach { session ->
                            Row(
                                Modifier.fillMaxWidth().padding(start = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        dayShort(session.dayOfWeek),
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    "${time(session.startHour, session.startMinute)} – ${time(session.endHour, session.endMinute)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = { vm.removeImportSession(subject.key, session) }) {
                                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_remove), modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DoneState(state: TimetableImportState.Done, onView: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(88.dp))
        Spacer(Modifier.height(20.dp))
        Text(stringResource(R.string.ai_import_done_title), style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.ai_import_done_body, state.subjects, state.classes),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center
        )
        if (state.skipped > 0) {
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.ai_import_done_skipped, state.skipped),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
        Spacer(Modifier.height(28.dp))
        Button(onClick = onView, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Text(stringResource(R.string.ai_import_view_week))
        }
    }
}

private fun dayShort(calendarDay: Int): String {
    val dow = if (calendarDay == 1) DayOfWeek.SUNDAY else DayOfWeek.of(calendarDay - 1)
    return dow.getDisplayName(TextStyle.SHORT, Locale.getDefault())
}

private val timeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.getDefault())
private fun time(h: Int, m: Int): String = LocalTime.of(h, m).format(timeFormatter)

private sealed interface Encoded {
    data class Ok(val mime: String, val base64: String) : Encoded
    data class Fail(val messageRes: Int) : Encoded
}

/** Images are downscaled to keep uploads small; PDFs are sent as-is (max 10 MB). */
private fun encodeForUpload(context: Context, uri: Uri): Encoded {
    return try {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri) ?: ""
        if (mime == "application/pdf") {
            val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return Encoded.Fail(R.string.ai_error_file)
            if (bytes.size > 10 * 1024 * 1024) return Encoded.Fail(R.string.ai_error_too_large)
            return Encoded.Ok(mime, Base64.encodeToString(bytes, Base64.NO_WRAP))
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) return Encoded.Fail(R.string.ai_error_file)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 2000) sample *= 2
        val bitmap = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return Encoded.Fail(R.string.ai_error_file)

        val longest = maxOf(bitmap.width, bitmap.height)
        val scaled = if (longest > 2400) {
            val f = 2400f / longest
            Bitmap.createScaledBitmap(bitmap, (bitmap.width * f).toInt(), (bitmap.height * f).toInt(), true)
        } else bitmap
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 88, out)
        Encoded.Ok("image/jpeg", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
    } catch (e: Exception) {
        Encoded.Fail(R.string.ai_error_file)
    }
}
