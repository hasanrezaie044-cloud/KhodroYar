package com.khodroyar.app.ui.screens

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import com.khodroyar.app.ui.components.money
import com.khodroyar.app.data.backup.RecordAttachmentFiles
import com.khodroyar.app.data.db.RecordAttachmentEntity
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.ui.components.LocalToast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Add/copy, view, replace, remove and restore-to-gallery for a persisted record image. */
@Composable
fun RecordAttachmentsPanel(repository: AppRepository, recordType: String, recordId: String) {
    val context = LocalContext.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val attachments by repository.attachments(recordType, recordId).collectAsState(initial = emptyList())
    var replacingId by remember(recordType, recordId) { mutableStateOf<String?>(null) }
    var viewing by remember { mutableStateOf<RecordAttachmentEntity?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        val oldId = replacingId
        replacingId = null
        if (uri != null) scope.launch {
            val copied = withContext(Dispatchers.IO) { RecordAttachmentFiles.import(context, uri) }
            if (copied != null) {
                try {
                    repository.addAttachment(recordType, recordId, copied)
                    // Keep the old image intact until the new private copy is registered.
                    oldId?.let { repository.removeAttachment(it) }
                } catch (_: Exception) {
                    withContext(Dispatchers.IO) { RecordAttachmentFiles.deleteOwned(context, copied.filePath) }
                    toast.show("پیوست ثبت نشد")
                }
            } else toast.show("فایل انتخابی تصویر معتبر نیست یا بزرگ‌تر از حد مجاز است")
        }
    }

    // Board 08: «پیوست‌ها (n)» with square thumbnails and a dashed «add photo» tile at the end of the row.
    // Replace / save to gallery / remove live in the viewer, opened by tapping a thumbnail.
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("پیوست‌ها (${money(attachments.size)})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(attachments, key = { it.id }) { row ->
                val bitmap = remember(row.filePath) {
                    runCatching { BitmapFactory.decodeFile(row.filePath)?.asImageBitmap() }.getOrNull()
                }
                Surface(onClick = { viewing = row }, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.size(86.dp).testTag("record-attachment-${row.id}")) {
                    if (bitmap != null) Image(bitmap, "نمایش تصویر پیوست", Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp)),
                        contentScale = ContentScale.Crop)
                    else Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Outlined.BrokenImage, "تصویر در دسترس نیست", tint = MaterialTheme.colorScheme.error)
                    }
                }
            }
            item(key = "add") {
                Box(Modifier.size(86.dp).clip(RoundedCornerShape(18.dp))
                    .dashedBorder(MaterialTheme.colorScheme.outline, 18.dp)
                    .clickable(onClickLabel = "افزودن عکس") { replacingId = null; picker.launch("image/*") }
                    .testTag("record-attachment-add"), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.AddAPhoto, "افزودن عکس", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }

    viewing?.let { attachment ->
        val bitmap = remember(attachment.filePath) {
            runCatching { BitmapFactory.decodeFile(attachment.filePath)?.asImageBitmap() }.getOrNull()
        }
        AlertDialog(
            onDismissRequest = { viewing = null },
            title = { Text("تصویر پیوست") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (bitmap == null) Text("تصویر در دسترس نیست.")
                    else Image(bitmap, "تصویر رکورد", Modifier.clip(RoundedCornerShape(12.dp)))
                    OutlinedButton(onClick = { replacingId = attachment.id; viewing = null; picker.launch("image/*") }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Outlined.SwapHoriz, null); Spacer(Modifier.width(4.dp)); Text("تعویض تصویر")
                    }
                    if (RecordAttachmentFiles.canRestoreToGallery()) OutlinedButton(onClick = {
                        scope.launch {
                            val saved = withContext(Dispatchers.IO) { runCatching { RecordAttachmentFiles.restoreToGallery(context, attachment) }.getOrNull() }
                            toast.show(if (saved != null) "تصویر در گالری ذخیره شد" else "ذخیره در گالری انجام نشد؛ پیوست برنامه دست‌نخورده است")
                        }
                    }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Outlined.SaveAlt, null); Spacer(Modifier.width(4.dp)); Text("بازگردانی به گالری")
                    }
                    OutlinedButton(onClick = { viewing = null; scope.launch { repository.removeAttachment(attachment.id) } }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Outlined.Delete, null, tint = MaterialTheme.colorScheme.error); Spacer(Modifier.width(4.dp))
                        Text("حذف پیوست", color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { viewing = null }) { Text("بستن") } },
        )
    }
}
