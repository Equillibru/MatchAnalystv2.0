package com.rk.betanalyst.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rk.betanalyst.ui.redesign.RdPrimaryButton
import com.rk.betanalyst.ui.redesign.RdSecondaryButton
import com.rk.betanalyst.ui.redesign.RdTextField
import com.rk.betanalyst.ui.redesign.rd
import com.rk.betanalyst.v2.AvatarCatalog
import com.rk.betanalyst.v2.ProfileEdit
import com.rk.betanalyst.v2.ProfileStore
import com.rk.betanalyst.v2.TermsText
import kotlinx.coroutines.launch

/**
 * The screen behind the account circle in the title row (owner request 18 Nov): your avatar and name, the Theme picker right
 * here, then Account, Terms and age confirmation, and Settings. Avatars are presets only (PRD A2): no upload, camera or gallery.
 */
@Composable
fun ProfileScreen(onAccount: () -> Unit, onTerms: () -> Unit, onSettings: () -> Unit) {
    val c = rd()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val p by ProfileStore.state.collectAsState()
    var pickerOpen by remember { mutableStateOf(false) }
    var editingName by remember { mutableStateOf(false) }
    var nameText by remember { mutableStateOf("") }
    var nameError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { ProfileStore.refresh(context) }

    Column(
        Modifier.fillMaxSize().background(c.bg).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Avatar and name
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(
                Modifier.size(72.dp).clip(CircleShape)
                    .clickable(enabled = p.signedIn) { pickerOpen = true }
                    .semantics { role = Role.Button; contentDescription = if (p.signedIn) "Your picture. ${AvatarCatalog.description(p.avatarId)}. Tap to change." else "Your picture. Sign in to choose one." },
            ) { AvatarView(p.avatarId, p.initials, 72.dp) }
            Column(Modifier.weight(1f)) {
                Text(p.displayName ?: if (p.signedIn) "Loading your profile..." else "Not signed in", color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                p.email?.let { Text(it, color = c.muted, fontSize = 13.sp) }
            }
        }
        if (p.signedIn) {
            // Stacked, not side by side: at 200% font size two pills would not fit on one line.
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RdSecondaryButton("Choose a picture", onClick = { pickerOpen = true })
                RdSecondaryButton("Edit name", onClick = { editingName = !editingName; nameText = p.displayName.orEmpty(); nameError = null })
            }
            if (editingName) {
                RdTextField(nameText, { nameText = it.take(ProfileEdit.NAME_MAX + 6); nameError = null }, "Display name", isError = nameError != null,
                    supporting = nameError ?: "${ProfileEdit.NAME_MIN} to ${ProfileEdit.NAME_MAX} characters. Shown to people in your tournaments.")
                RdPrimaryButton(if (p.saving) "Saving..." else "Save name", enabled = !p.saving, onClick = {
                    scope.launch { val e = ProfileStore.setName(context, nameText); if (e == null) editingName = false else nameError = e }
                })
            }
            p.message?.let { Text(it, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
        } else {
            Text("Sign in to choose a picture and a name. Themes work without signing in.", color = c.muted, fontSize = 14.sp)
        }

        // Theme
        Text("Theme", color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
        ThemePicker()

        // Entries
        Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Entry(Icons.Filled.AccountCircle, "Account", "Sign in with Google, sign out, and the shared forecasts", onAccount)
            Entry(Icons.Filled.Gavel, TermsText.MENU_TITLE, TermsText.MENU_HINT, onTerms)
            Entry(Icons.Filled.Settings, "Settings", "Keys, notifications and preferences", onSettings)
        }
    }

    if (pickerOpen) AvatarPicker(selected = p.avatarId, initials = p.initials, onPick = { id -> scope.launch { ProfileStore.setAvatar(context, id) }; pickerOpen = false }, onDismiss = { pickerOpen = false })
}

@Composable
private fun Entry(icon: ImageVector, title: String, hint: String, onClick: () -> Unit) {
    val c = rd()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, contentDescription = null, tint = c.green, modifier = Modifier.size(26.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(hint, color = c.muted, fontSize = 13.sp)
        }
    }
}

/** A scrollable grid of the 64 presets (48dp targets). Preset 1 shows your initials. Tap one to choose it and close. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AvatarPicker(selected: Int, initials: String, onPick: (Int) -> Unit, onDismiss: () -> Unit) {
    val c = rd()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = c.card) {
        Text("Choose a picture", color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 20.dp))
        Text("Pictures are presets. Your first one shows your initials. People in your tournaments see the one you pick.", color = c.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
        LazyVerticalGrid(
            columns = GridCells.Adaptive(56.dp),
            modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).padding(horizontal = 12.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(AvatarCatalog.all) { id ->
                val on = id == selected
                Box(
                    Modifier.size(56.dp).clip(CircleShape)
                        .border(if (on) 3.dp else 0.dp, if (on) c.green else c.card, CircleShape).padding(4.dp)
                        .clickable(role = Role.RadioButton) { onPick(id) }
                        .semantics { contentDescription = AvatarCatalog.description(id) + if (on) ", selected" else "" },
                    contentAlignment = Alignment.Center,
                ) { AvatarView(id, initials, 46.dp) }
            }
        }
    }
}
