package com.khodroyar.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import com.khodroyar.app.ui.components.FieldShape

/** Big round A1: longest «توضیحات» kept for one service (a few paragraphs; protects the backup and the UI). */
internal const val SERVICE_DESCRIPTION_MAX = 2000

/**
 * Big round A1 «توضیحات»: free text about one service, stored in `services.description` (DB v11) and carried
 * by the normal backup. Shared by the step-by-step wizard (step 3) and the one-page form.
 */
@Composable
internal fun ServiceDescriptionField(value: String, onValue: (String) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().testTag("service-description-section")) {
        Row(Modifier.padding(start = 2.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.AutoMirrored.Outlined.Notes, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Text("توضیحات", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text("— اختیاری", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        OutlinedTextField(
            value = value,
            onValueChange = { onValue(it.take(SERVICE_DESCRIPTION_MAX)) },
            placeholder = { Text("هر نکته‌ای دربارهٔ این سرویس…") },
            minLines = 3,
            maxLines = 8,
            shape = FieldShape,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Default),
            supportingText = if (value.length > SERVICE_DESCRIPTION_MAX - 200) {
                { Text("${value.length} / $SERVICE_DESCRIPTION_MAX") }
            } else null,
            modifier = Modifier.fillMaxWidth().testTag("service-description"),
        )
    }
}
