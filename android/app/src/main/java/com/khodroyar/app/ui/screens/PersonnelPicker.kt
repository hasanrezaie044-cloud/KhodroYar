package com.khodroyar.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.khodroyar.app.core.records.PersonnelLinks
import com.khodroyar.app.data.db.PersonnelEntity

/**
 * DB v9 (board 29): links a service to saved personnel. Selecting a person also adds their name to the
 * passengers text (and deselecting removes it), so the text the driver sees and the link never disagree.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PersonnelChips(
    people: List<PersonnelEntity>,
    linkedIds: String,
    passengers: String,
    onChange: (ids: String, passengers: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (people.isEmpty()) return
    Column(modifier.testTag("personnel-chips")) {
        Text("از فهرست پرسنل", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            people.forEach { person ->
                val selected = PersonnelLinks.contains(linkedIds, person.id)
                FilterChip(
                    selected = selected,
                    onClick = {
                        val ids = PersonnelLinks.toggle(linkedIds, person.id)
                        val text = if (selected) PersonnelLinks.withoutName(passengers, person.name)
                        else PersonnelLinks.withName(passengers, person.name)
                        onChange(ids, text)
                    },
                    label = { Text(person.name.ifBlank { person.personnelCode }, maxLines = 1) },
                    leadingIcon = { Icon(if (selected) Icons.Outlined.Check else Icons.Outlined.PersonOutline, null, Modifier.size(16.dp)) },
                    modifier = Modifier.testTag("personnel-chip-${person.id}"),
                )
            }
        }
    }
}
