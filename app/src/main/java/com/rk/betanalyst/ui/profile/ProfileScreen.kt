package com.rk.betanalyst.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.ui.redesign.RdPrimaryButton
import com.rk.betanalyst.ui.redesign.RdTextField
import com.rk.betanalyst.ui.redesign.rd
import com.rk.betanalyst.v2.AvatarCatalog
import com.rk.betanalyst.v2.ProfileEdit
import com.rk.betanalyst.v2.LocalPhotoStore
import com.rk.betanalyst.v2.PhotoText
import com.rk.betanalyst.v2.ProfileStore
import com.rk.betanalyst.v2.ProfileText
import com.rk.betanalyst.v2.TermsText
import kotlinx.coroutines.launch

/**
 * The screen behind the account circle in the title row (owner requests 18 Nov): your picture and name, ONE `Personalise` button
 * (photo from this phone, preset pictures, name), ONE `Theme: <name>` row that opens a compact swatch sheet, then Account,
 * Terms and disclaimer, and Settings. Fits on one screen at the default font size (budget in [ProfileText.heightDp]).
 * Preset pictures are what other people see (PRD A2); a photo from the phone is shown only on this phone and is never uploaded.
 */
@Composable
fun ProfileScreen(onAccount: () -> Unit, onTerms: () -> Unit, onSettings: () -> Unit) {
    val c = rd()
    val context = LocalContext.current
    val p by ProfileStore.state.collectAsState()
    var personaliseOpen by remember { mutableStateOf(false) }
    var themeOpen by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { ProfileStore.refresh(context) }

    Column(
        Modifier.fillMaxSize().background(c.bg).verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, top = ProfileText.PAD_TOP.dp, bottom = ProfileText.PAD_BOTTOM.dp),
        verticalArrangement = Arrangement.spacedBy(ProfileText.GAP.dp),
    ) {
        // Picture and name
        Row(Modifier.heightIn(min = ProfileText.HEADER_ROW.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(
                Modifier.size(ProfileText.HEADER_ROW.dp).clip(CircleShape)
                    .clickable(enabled = p.signedIn) { personaliseOpen = true }
                    .semantics { role = Role.Button; contentDescription = if (p.signedIn) "Your picture. ${AvatarCatalog.description(p.avatarId)}. Tap to personalise." else "Your picture. Sign in to choose one." },
            ) { MyAvatar(p.avatarId, p.initials, ProfileText.HEADER_ROW.dp) }
            Column(Modifier.weight(1f)) {
                Text(p.displayName ?: if (p.signedIn) "Loading your profile..." else "Not signed in", color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                p.email?.let { Text(it, color = c.muted, fontSize = 13.sp) }
            }
        }
        if (p.signedIn) {
            WrapButton(ProfileText.PERSONALISE, { personaliseOpen = true }, Modifier.fillMaxWidth().semantics { contentDescription = ProfileText.PERSONALISE_SPOKEN })
            p.message?.let { Text(it, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
        } else {
            Text(ProfileText.SIGNED_OUT_NOTE, color = c.muted, fontSize = 14.sp)
        }

        ThemeRow { themeOpen = true }

        // Entries
        Column(verticalArrangement = Arrangement.spacedBy(ProfileText.ENTRY_GAP.dp)) {
            Entry(Icons.Filled.AccountCircle, ProfileText.ACCOUNT_TITLE, ProfileText.ACCOUNT_HINT, onAccount)
            Entry(Icons.Filled.Gavel, TermsText.MENU_TITLE, TermsText.MENU_HINT, onTerms)
            Entry(Icons.Filled.Settings, ProfileText.SETTINGS_TITLE, ProfileText.SETTINGS_HINT, onSettings)
        }
    }

    if (personaliseOpen) PersonaliseSheet(onDismiss = { personaliseOpen = false })
    if (themeOpen) ThemeSheet(onDismiss = { themeOpen = false })
}

/** A secondary button that is at least 48 dp tall and grows with the text (wraps at large font sizes instead of cutting it). */
@Composable
private fun WrapButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = rd()
    Box(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(c.inner)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = c.text, fontWeight = FontWeight.Bold, fontSize = 15.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
}

@Composable
private fun Entry(icon: ImageVector, title: String, hint: String, onClick: () -> Unit) {
    val c = rd()
    Row(
        Modifier.fillMaxWidth().heightIn(min = ProfileText.ENTRY.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = c.green, modifier = Modifier.size(26.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(hint, color = c.muted, fontSize = 13.sp)
        }
    }
}

/**
 * Personalise: one sheet for the picture and the name. Top to bottom: your photo from this phone (Photo Picker, no permission; never
 * uploaded) with `Remove photo`, the display name editor, and the 64 preset pictures other players see.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PersonaliseSheet(onDismiss: () -> Unit) {
    val c = rd()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val p by ProfileStore.state.collectAsState()
    val photo by LocalPhotoStore.bitmap.collectAsState()
    var nameText by remember { mutableStateOf(p.displayName.orEmpty()) }
    var nameError by remember { mutableStateOf<String?>(null) }
    var nameSaved by remember { mutableStateOf(false) }
    var photoMessage by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { photoMessage = if (LocalPhotoStore.save(context, uri)) PhotoText.SAVED else PhotoText.FAILED }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = c.card) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(ProfileText.PERSONALISE, color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })

            // Photo from this phone
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                MyAvatar(p.avatarId, p.initials, 64.dp)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    WrapButton(PhotoText.BUTTON, { photoMessage = null; picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, Modifier.fillMaxWidth())
                    if (photo != null) WrapButton(PhotoText.REMOVE, { LocalPhotoStore.clear(context); photoMessage = PhotoText.REMOVED }, Modifier.fillMaxWidth())
                }
            }
            Text(PhotoText.PRIVACY, color = c.muted, fontSize = 13.sp)
            if (photo != null) Text(PhotoText.ON_NOW, color = c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            photoMessage?.let { Text(it, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }

            // Name
            Text(PhotoText.NAME_HEADING, color = c.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
            RdTextField(
                nameText, { nameText = it.take(ProfileEdit.NAME_MAX + 6); nameError = null; nameSaved = false }, "Display name", isError = nameError != null,
                supporting = nameError ?: "${ProfileEdit.NAME_MIN} to ${ProfileEdit.NAME_MAX} characters. Shown to people in your tournaments.",
            )
            RdPrimaryButton(if (p.saving) "Saving..." else if (nameSaved) "Saved" else "Save name", enabled = !p.saving && nameText.trim() != p.displayName.orEmpty(), onClick = {
                scope.launch { val e = ProfileStore.setName(context, nameText); if (e == null) nameSaved = true else nameError = e }
            })

            // Presets
            Text(PhotoText.PRESETS_HEADING, color = c.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
            Text(PhotoText.PRESETS_NOTE, color = c.muted, fontSize = 13.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AvatarCatalog.all.forEach { id ->
                    val on = id == p.avatarId
                    Box(
                        Modifier.size(56.dp).clip(CircleShape)
                            .border(if (on) 3.dp else 0.dp, if (on) c.green else c.card, CircleShape).padding(4.dp)
                            .clickable(role = Role.RadioButton) { scope.launch { ProfileStore.setAvatar(context, id) } }
                            .semantics { contentDescription = AvatarCatalog.description(id) + if (on) ", selected" else "" },
                        contentAlignment = Alignment.Center,
                    ) { AvatarView(id, p.initials, 46.dp) }
                }
            }
            p.message?.let { Text(it, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
            WrapButton(ProfileText.DONE, onDismiss, Modifier.fillMaxWidth())
        }
    }
}
