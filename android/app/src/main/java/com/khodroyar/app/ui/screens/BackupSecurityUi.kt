package com.khodroyar.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.khodroyar.app.data.backup.AutoBackup
import com.khodroyar.app.security.BackupCrypto
import com.khodroyar.app.ui.components.FieldShape

/**
 * Password entry for creating (password + confirmation) or opening an encrypted backup.
 * The typed text lives only in this dialog's state and is handed over as a CharArray that
 * the caller wipes; it is never stored, logged or put into a backup.
 */
@Composable
fun BackupPasswordDialog(
    creating: Boolean,
    error: String?,
    onConfirm: (CharArray) -> Unit,
    onDismiss: () -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    val problem = if (creating && password.isNotEmpty()) BackupCrypto.passwordProblem(password.toCharArray(), confirm.toCharArray()) else null
    val ready = if (creating) password.isNotEmpty() && problem == null else password.isNotEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(if (creating) "backup-password-create" else "backup-password-open"),
        title = { Text(if (creating) "رمز پشتیبان" else "رمز این پشتیبان") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (creating) "پشتیبان با AES-256-GCM و رمزی که اینجا تعیین می‌کنید رمزنگاری می‌شود. رمز هیچ‌جا ذخیره نمی‌شود و قابل بازیابی نیست؛ بدون آن، فایل باز نمی‌شود. رمز را جای امنی یادداشت کنید."
                    else "این فایل رمزنگاری‌شده است. رمزی را که هنگام ساخت پشتیبان تعیین کردید وارد کنید.",
                    style = MaterialTheme.typography.bodySmall,
                )
                val toggle: @Composable () -> Unit = {
                    IconButton(onClick = { visible = !visible }) {
                        Icon(if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (visible) "پنهان کردن رمز" else "نمایش رمز")
                    }
                }
                OutlinedTextField(
                    password, { password = it }, singleLine = true, shape = FieldShape,
                    label = { Text("رمز") },
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = toggle,
                    modifier = Modifier.fillMaxWidth().testTag("backup-password"),
                )
                if (creating) OutlinedTextField(
                    confirm, { confirm = it }, singleLine = true, shape = FieldShape,
                    label = { Text("تکرار رمز") },
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth().testTag("backup-password-confirm"),
                )
                if (creating) Text("حداقل ${BackupCrypto.MIN_PASSWORD_LENGTH} نویسه؛ عبارت طولانی‌تر امن‌تر است. حروف فارسی (ی/ي، ک/ك) و ارقام فارسی یکسان حساب می‌شوند.",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                (error ?: problem?.takeIf { confirm.isNotEmpty() || password.length < BackupCrypto.MIN_PASSWORD_LENGTH })?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("backup-password-error"))
                }
            }
        },
        confirmButton = {
            Button(enabled = ready, modifier = Modifier.testTag("backup-password-ok"), onClick = {
                val chars = password.toCharArray()
                password = ""; confirm = ""
                onConfirm(chars)
            }) { Text(if (creating) "رمزنگاری و ادامه" else "بازکردن") }
        },
        dismissButton = { TextButton(onClick = { password = ""; confirm = ""; onDismiss() }) { Text("انصراف") } },
    )
}

/** Non-dismissable progress while encrypting, decrypting or restoring. */
@Composable
fun BackupBusyDialog(text: String) {
    AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        modifier = Modifier.testTag("backup-busy"),
        confirmButton = {},
        text = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                Spacer(Modifier.width(14.dp))
                Text(text, style = MaterialTheme.typography.bodyMedium)
            }
        },
    )
}

/** The daily copies: plain JSON in Documents/KhodroYar/Backups (A3), plus older encrypted private ones. */
@Composable
fun AutoBackupPickerDialog(entries: List<AutoBackup.Entry>, onPick: (AutoBackup.Entry) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("auto-backup-picker"),
        title = { Text("پشتیبان‌های خودکار این گوشی") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("فایل‌های روزانهٔ ${AutoBackup.PLACE}؛ پیش از جایگزینی، پیش‌نمایش نشان داده می‌شود.", style = MaterialTheme.typography.bodySmall)
                if (entries.isEmpty()) Text("هنوز پشتیبان خودکاری ساخته نشده است.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                entries.forEach { entry ->
                    Surface(onClick = { onPick(entry) }, shape = FieldShape, color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .testTag(if (entry.encrypted) "auto-backup-encrypted-${entry.date}" else "auto-backup-${entry.date}")) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (entry.encrypted) "${entry.date} · رمزدار (نسخهٔ قبلی)" else entry.date, Modifier.weight(1f),
                                style = MaterialTheme.typography.titleSmall)
                            Text("${(entry.sizeBytes + 1023) / 1024} KB", style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("بستن") } },
    )
}

/** After restoring an old plaintext file: offer the encrypted replacement (no upload). */
@Composable
fun LegacyMigrationDialog(onCreateEncrypted: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("legacy-migration"),
        title = { Text("پشتیبان رمزدار جدید بسازید") },
        text = {
            Text("اطلاعات از یک فایل قدیمی رمزنگاری‌نشده بازگردانی شد. پیشنهاد می‌شود همین حالا یک پشتیبان رمزدار بسازید و پس از اطمینان، فایل قدیمی رمزنگاری‌نشده را خودتان حذف کنید. چیزی به اینترنت ارسال نمی‌شود.",
                style = MaterialTheme.typography.bodyMedium)
        },
        confirmButton = { Button(onClick = onCreateEncrypted, modifier = Modifier.testTag("legacy-migrate-now")) { Text("ساخت پشتیبان رمزدار") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("بعداً") } },
    )
}
