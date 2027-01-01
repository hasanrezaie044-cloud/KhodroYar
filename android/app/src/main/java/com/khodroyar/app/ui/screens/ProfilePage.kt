package com.khodroyar.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.khodroyar.app.R
import com.khodroyar.app.data.prefs.AppSettings
import com.khodroyar.app.data.repo.AppRepository
import com.khodroyar.app.ui.components.*
import com.khodroyar.app.ui.theme.AppDimens
import com.khodroyar.app.workreport.company.CompanyReportSource

/** 8.0.0: the bundled driver avatars (8 men, 2 women); index 0 = the initial letter. */
internal val PROFILE_AVATARS = intArrayOf(
    R.drawable.profile_avatar_01, R.drawable.profile_avatar_02, R.drawable.profile_avatar_03, R.drawable.profile_avatar_04,
    R.drawable.profile_avatar_05, R.drawable.profile_avatar_06, R.drawable.profile_avatar_07, R.drawable.profile_avatar_08,
    R.drawable.profile_avatar_09, R.drawable.profile_avatar_10,
)

@Composable
internal fun ProfileAvatar(settings: AppSettings, size: Dp, avatarId: Int = settings.avatarId) {
    val scheme = MaterialTheme.colorScheme
    Box(Modifier.size(size).clip(CircleShape).background(scheme.secondaryContainer), contentAlignment = Alignment.Center) {
        val res = PROFILE_AVATARS.getOrNull(avatarId - 1)
        if (res != null) Image(painterResource(res), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Text(settings.userFirstName.trim().take(1).ifBlank { "؟" }, style = MaterialTheme.typography.headlineSmall,
            color = scheme.onSecondaryContainer, fontWeight = FontWeight.Bold)
    }
}

/**
 * 8.0.0 «پروفایل» redesign: hero with avatar, avatar picker, personal / work / vehicle groups. Driver code, company,
 * name, plate and car type are the header of the company «صورت حساب کارکرد» form.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProfilePage(repository: AppRepository, settings: AppSettings) {
    val toast = LocalToast.current
    val scheme = MaterialTheme.colorScheme
    var first by rememberSaveable(settings.userFirstName) { mutableStateOf(settings.userFirstName) }
    var last by rememberSaveable(settings.userLastName) { mutableStateOf(settings.userLastName) }
    var code by rememberSaveable(settings.driverCode) { mutableStateOf(settings.driverCode) }
    var company by rememberSaveable(settings.companyName) { mutableStateOf(settings.companyName) }
    var car by rememberSaveable(settings.vehicleName) { mutableStateOf(settings.vehicleName) }
    var plate by rememberSaveable(settings.vehiclePlate) { mutableStateOf(settings.vehiclePlate) }
    var avatar by rememberSaveable(settings.avatarId) { mutableIntStateOf(settings.avatarId) }
    var picker by rememberSaveable { mutableStateOf(false) }
    val draft = settings.copy(userFirstName = first, userLastName = last, driverCode = code, companyName = company,
        vehicleName = car, vehiclePlate = plate, avatarId = avatar)
    val missing = CompanyReportSource.profile(draft).missing()
    val dirty = draft != settings

    Column(Modifier.fillMaxWidth().testTag("profile-page"), verticalArrangement = Arrangement.spacedBy(AppDimens.gap)) {
        /* ---------------------------------------------------------------- hero */
        Surface(shape = RoundedCornerShape(28.dp), color = scheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Column(
                Modifier.background(Brush.verticalGradient(listOf(scheme.primaryContainer.copy(alpha = 0.7f), scheme.surfaceContainerLow)))
                    .padding(vertical = 22.dp, horizontal = 16.dp).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(contentAlignment = Alignment.BottomStart) {
                    Box(Modifier.border(3.dp, scheme.surface, CircleShape).clickable { picker = !picker }.testTag("profile-avatar")) {
                        ProfileAvatar(draft, 96.dp)
                    }
                    Surface(shape = CircleShape, color = scheme.primary, contentColor = scheme.onPrimary, modifier = Modifier.size(32.dp)
                        .clickable { picker = !picker }) {
                        Box(contentAlignment = Alignment.Center) { Icon(Icons.Outlined.Edit, tr("تغییر تصویر", "Change picture"), Modifier.size(16.dp)) }
                    }
                }
                Text("$first $last".trim().ifBlank { tr("کاربر خودرویار", "KhodroYar user") }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TonePill(if (settings.isRental) tr("اجاره", "Rental") else tr("پیمانکار شرکت", "Company contractor"), tone = Tone.SECONDARY)
                    if (code.isNotBlank()) TonePill(tr("کد ", "Code ") + code.trim(), tone = Tone.PRIMARY, icon = Icons.Outlined.Badge)
                }
                if (company.isNotBlank()) Text(company.trim(), style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            }
        }

        /* --------------------------------------------------------- avatar grid */
        if (picker) SurfaceCard(Modifier.testTag("profile-avatar-picker")) {
            Text(tr("تصویر پروفایل", "Profile picture"), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), maxItemsInEachRow = 4) {
                (0..PROFILE_AVATARS.size).forEach { id ->
                    val selected = id == avatar
                    Box(Modifier.size(64.dp).clip(CircleShape)
                        .border(if (selected) 3.dp else 1.dp, if (selected) scheme.primary else scheme.outlineVariant, CircleShape)
                        .clickable { avatar = id }.padding(4.dp).testTag("profile-avatar-$id"), contentAlignment = Alignment.Center) {
                        ProfileAvatar(draft, 56.dp, id)
                    }
                }
            }
        }

        /* -------------------------------------------------- company-form status */
        val pair = toneColors(if (missing.isEmpty()) Tone.POSITIVE else Tone.WARNING)
        Surface(shape = RoundedCornerShape(18.dp), color = pair.container, contentColor = pair.content, modifier = Modifier.fillMaxWidth().testTag("profile-company-status")) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (missing.isEmpty()) Icons.Outlined.TaskAlt else Icons.Outlined.TableChart, null)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(tr("سربرگ فرم شرکت", "Company form header"), fontWeight = FontWeight.Bold)
                    Text(if (missing.isEmpty()) tr("کامل است؛ در صورت حساب کارکرد چاپ می‌شود.", "Complete.")
                        else tr("کامل کنید: ", "Missing: ") + missing.joinToString("، "), style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        /* --------------------------------------------------------------- fields */
        ProfileGroup(Icons.Outlined.Person, tr("مشخصات فردی", "Personal")) {
            TextFieldR(tr("نام", "First name"), first, { first = it }, Modifier.testTag("profile-first"))
            TextFieldR(tr("نام خانوادگی", "Last name"), last, { last = it }, Modifier.testTag("profile-last"))
        }
        ProfileGroup(Icons.Outlined.Work, tr("کار و شرکت", "Work")) {
            DigitsField(tr("کد راننده", "Driver code"), code, { code = it }, Modifier.testTag("profile-driver-code"), maxLength = 10, showCounter = false, imeAction = ImeAction.Next)
            TextFieldR(tr("نام شرکت", "Company"), company, { company = it }, Modifier.testTag("profile-company"))
        }
        ProfileGroup(Icons.Outlined.DirectionsCar, tr("خودرو", "Vehicle")) {
            TextFieldR(tr("نوع خودرو", "Car type"), car, { car = it }, Modifier.testTag("profile-car"))
            TextFieldR(tr("شماره خودرو (پلاک)", "Plate"), plate, { plate = it }, Modifier.testTag("profile-plate"))
            parsePlate(plate.toLatinDigits())?.let { p -> IranPlate(p[0], p[1], p[2], p[3]) }
        }

        val needFirst = tr("نام را وارد کنید", "Enter first name")
        val needLast = tr("نام خانوادگی را وارد کنید", "Enter last name")
        val saved = tr("پروفایل ذخیره شد", "Profile saved")
        Button(
            onClick = {
                if (first.isBlank()) { toast.show(needFirst); return@Button }
                if (last.isBlank()) { toast.show(needLast); return@Button }
                repository.updateSettings {
                    it.copy(userFirstName = first.trim(), userLastName = last.trim(), driverCode = code.trim(), companyName = company.trim(),
                        vehicleName = car.trim(), vehiclePlate = plate.trim(), avatarId = avatar)
                }
                toast.show(saved)
            },
            enabled = dirty,
            modifier = Modifier.fillMaxWidth().heightIn(min = AppDimens.buttonHeight).testTag("profile-save"), shape = FieldShape,
        ) { Icon(Icons.Outlined.Check, null); Spacer(Modifier.width(6.dp)); Text(tr("ذخیره", "Save")) }
    }
}

@Composable
private fun ProfileGroup(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, content: @Composable ColumnScope.() -> Unit) {
    SurfaceCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ShapeIcon(icon, tone = Tone.PRIMARY, size = 32.dp)
            Spacer(Modifier.width(10.dp))
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}
