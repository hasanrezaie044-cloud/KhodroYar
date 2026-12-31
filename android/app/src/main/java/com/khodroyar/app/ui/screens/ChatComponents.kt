package com.khodroyar.app.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.khodroyar.app.R
import com.khodroyar.app.ai.*
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ChatBrandIcon(brand: String, modifier: Modifier = Modifier.size(22.dp)) {
    if (brand.lowercase() == "qwen") Icon(painterResource(R.drawable.ai_brand_qwen), null, modifier = modifier, tint = MaterialTheme.colorScheme.onSurface)
    else Icon(if (brand == "local") Icons.Outlined.OfflineBolt else Icons.Outlined.Memory, null, modifier = modifier)
}

/** Human-readable state of the offline Qwen intelligence (no network, no model load just for this). */
internal fun qwenStatusText(state: QwenAvailability, reason: String = ""): String = when (state) {
    QwenAvailability.READY -> "آماده · فایل مدل گزارش‌خوان روی گوشی است"
    QwenAvailability.NOT_DOWNLOADED -> "مدل هنوز دانلود نشده؛ یک بار از گزارش‌خوان هوشمند دانلود کنید (همان فایل، بدون دانلود دوم)"
    QwenAvailability.READER_BUSY -> "گزارش‌خوان در حال خواندن است؛ اولویت با آن است"
    QwenAvailability.UNSUPPORTED -> "روی این گوشی پشتیبانی نمی‌شود" + (if (reason.isNotBlank()) " ($reason)" else "")
}

/**
 * 7.2.0: choose one of the two on-device assistants (replaces the online provider/model picker).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatModeSheet(mode: AiMode, qwen: QwenAvailability, qwenReason: String, busy: Boolean,
    onMode: (AiMode) -> Unit, onOpenReader: () -> Unit, onSettings: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp), containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.testTag("ai-mode-sheet")) {
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("انتخاب دستیار", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text("هر دو روی همین گوشی کار می‌کنند و چیزی به اینترنت نمی‌فرستند.", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            ModeRow(selected = mode == AiMode.QWEN, enabled = !busy, brand = "qwen", title = "هوش آفلاین Qwen",
                subtitle = "گفتگوی آزاد فارسی، کار چندمرحله‌ای و پاسخ از سوابق شما · " + qwenStatusText(qwen, qwenReason),
                tag = "ai-mode-QWEN") { onMode(AiMode.QWEN) }
            ModeRow(selected = mode == AiMode.LOCAL, enabled = !busy, brand = "local", title = "دستیار داخلی",
                subtitle = "دستورهای کوتاه و سریع (ثبت، گزارش، کار خودکار) بدون مدل؛ همیشه در دسترس", tag = "ai-mode-LOCAL") { onMode(AiMode.LOCAL) }
            if (qwen == QwenAvailability.NOT_DOWNLOADED) OutlinedButton(onClick = onOpenReader, modifier = Modifier.fillMaxWidth().testTag("ai-open-reader")) {
                Icon(Icons.Outlined.DocumentScanner, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("رفتن به گزارش‌خوان برای دانلود مدل")
            }
            TextButton(onClick = onSettings, enabled = !busy, modifier = Modifier.fillMaxWidth().testTag("ai-mode-settings")) {
                Icon(Icons.Outlined.Tune, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("تنظیمات دستیار")
            }
        }
    }
}

@Composable
private fun ModeRow(selected: Boolean, enabled: Boolean, brand: String, title: String, subtitle: String, tag: String, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(18.dp),
        color = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
        modifier = Modifier.fillMaxWidth().testTag(tag).semantics { this.selected = selected }) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ChatBrandIcon(brand)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (selected) Icon(Icons.Outlined.CheckCircle, "انتخاب‌شده", tint = MaterialTheme.colorScheme.primary)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatOptionsSheet(taskCount: Int, enabled: Boolean, onNew: () -> Unit, onHistory: () -> Unit,
    onClear: () -> Unit, onTasks: () -> Unit, onSettings: () -> Unit, onDismiss: () -> Unit, onMemory: () -> Unit = {}) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 28.dp).testTag("ai-options-menu"),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("گزینه‌های گفتگو", Modifier.padding(start = 14.dp, bottom = 14.dp),
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            ChatOption("گفتگوی نو", Icons.Outlined.AddComment, enabled, onNew)
            ChatOption("تاریخچه", Icons.Outlined.History, enabled, onHistory)
            ChatOption("پاک‌سازی گفتگوها", Icons.Outlined.DeleteSweep, enabled, onClear, destructive = true)
            ChatOption("کارهای خودکار", Icons.Outlined.AutoAwesome, enabled, onTasks, count = taskCount)
            ChatOption("حافظه و کارهای دستیار", Icons.Outlined.Psychology, enabled, onMemory)
            HorizontalDivider(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
            ChatOption("تنظیمات دستیار", Icons.Outlined.Tune, enabled, onSettings)
        }
    }
}

@Composable
private fun ChatOption(title: String, icon: ImageVector, enabled: Boolean, onClick: () -> Unit, destructive: Boolean = false, count: Int? = null) {
    Surface(onClick = onClick, enabled = enabled, color = Color.Transparent, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Icon(icon, null, Modifier.size(23.dp), tint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge,
                color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            count?.let {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                    Text(it.toString(), Modifier.padding(horizontal = 10.dp, vertical = 4.dp).testTag("ai-task-count"),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatAttachmentSheet(onCamera: () -> Unit, onGallery: () -> Unit, onFile: () -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp).padding(bottom = 32.dp).testTag("ai-attachment-menu"),
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(Triple("دوربین", Icons.Outlined.PhotoCamera, onCamera), Triple("گالری", Icons.Outlined.PhotoLibrary, onGallery), Triple("فایل", Icons.Outlined.AttachFile, onFile))
                .forEachIndexed { index, (name, icon, action) ->
                    Surface(onClick = action, modifier = Modifier.weight(1f).testTag("ai-attachment-${listOf("camera", "gallery", "file")[index]}"),
                        shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Column(Modifier.padding(vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(icon, null, Modifier.size(26.dp)); Text(name, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
        }
    }
}

@Composable
internal fun ChatImageThumbnail(file: File, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val image by produceState<android.graphics.Bitmap?>(null, file.path, file.lastModified()) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, bounds)
                val options = BitmapFactory.Options().apply {
                    var sample = 1
                    while (bounds.outWidth / sample > 384 || bounds.outHeight / sample > 384) sample *= 2
                    inSampleSize = sample
                }
                BitmapFactory.decodeFile(file.path, options)
            }.getOrNull()
        }
    }
    Box(modifier.clip(RoundedCornerShape(16.dp)).then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center) {
        if (image != null) Image(requireNotNull(image).asImageBitmap(), "تصویر پیوست‌شده", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(Icons.Outlined.BrokenImage, "تصویر محلی در دسترس نیست", Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Only the outside Row is LTR: + stays physically left and send/voice physically right in Persian RTL. */
@Composable
internal fun ChatComposer(value: String, onChange: (String) -> Unit, image: File?, imageLoading: Boolean,
    enabled: Boolean, busy: Boolean, placeholder: String, onAdd: () -> Unit, onRemoveImage: () -> Unit,
    onSend: () -> Unit, onVoice: () -> Unit, allowAttach: Boolean = true) {
    Surface(color = MaterialTheme.colorScheme.background) {
        Surface(shape = RoundedCornerShape(30.dp), color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).testTag("ai-composer")) {
            Column {
                if (image != null || imageLoading) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    if (imageLoading) CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                    else Box {
                        ChatImageThumbnail(requireNotNull(image), Modifier.size(76.dp).testTag("ai-draft-image"))
                        FilledIconButton(onClick = onRemoveImage, enabled = !busy, modifier = Modifier.align(Alignment.TopEnd).size(30.dp),
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.surface)) {
                            Icon(Icons.Outlined.Close, "حذف تصویر", Modifier.size(17.dp))
                        }
                    }
                }
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (allowAttach) IconButton(onClick = onAdd, enabled = enabled, modifier = Modifier.size(48.dp).testTag("ai-attach")) {
                            Icon(Icons.Outlined.Add, "پیوست", Modifier.size(25.dp))
                        } else Spacer(Modifier.width(12.dp))
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                            BasicTextField(value, onChange, enabled = enabled, maxLines = 5,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface, textDirection = TextDirection.Content),
                                cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier.weight(1f).padding(horizontal = 4.dp, vertical = 10.dp).heightIn(min = 24.dp).testTag("ai-message-input"),
                                decorationBox = { inner -> Box(contentAlignment = Alignment.CenterStart) {
                                    if (value.isEmpty()) Text(placeholder, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    inner()
                                } })
                        }
                        val send = value.isNotBlank() || image != null
                        FilledIconButton(onClick = if (send) onSend else onVoice, enabled = enabled && !busy && !imageLoading,
                            modifier = Modifier.size(48.dp).testTag(if (send) "ai-send" else "ai-voice"),
                            colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primary)) {
                            Icon(if (send) Icons.Filled.ArrowUpward else Icons.Outlined.Mic, if (send) "ارسال" else "تایپ صوتی", Modifier.size(23.dp))
                        }
                    }
                }
            }
        }
    }
}
