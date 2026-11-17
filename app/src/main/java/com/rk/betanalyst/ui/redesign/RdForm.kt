package com.rk.betanalyst.ui.redesign

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Building blocks shared by the terms, create, join and invite screens. All colours come from the theme tokens (rd()). */

/** A text field in the theme's colours. Text colour on the field, label in the muted colour. */
@Composable
fun RdTextField(
    value: String, onValueChange: (String) -> Unit, label: String, modifier: Modifier = Modifier,
    singleLine: Boolean = true, keyboard: KeyboardType = KeyboardType.Text, supporting: String? = null, isError: Boolean = false,
    minLines: Int = 1,
) {
    val c = rd()
    OutlinedTextField(
        value = value, onValueChange = onValueChange, singleLine = singleLine, minLines = minLines,
        label = { Text(label) },
        supportingText = supporting?.let { { Text(it, color = c.muted) } },
        isError = isError,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = c.text, unfocusedTextColor = c.text, focusedBorderColor = c.green, unfocusedBorderColor = c.line,
            errorBorderColor = c.text, errorTextColor = c.text, errorLabelColor = c.text, errorCursorColor = c.text,
            focusedLabelColor = c.muted, unfocusedLabelColor = c.muted, cursorColor = c.green,
            focusedContainerColor = c.inner, unfocusedContainerColor = c.inner, errorContainerColor = c.inner,
        ),
        modifier = modifier.fillMaxWidth(),
    )
}

/** A tick box with its sentence, 48dp tall touch row. */
@Composable
fun RdCheckRow(checked: Boolean, text: String, onToggle: () -> Unit) {
    val c = rd()
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onToggle)
            .semantics(mergeDescendants = true) { role = Role.Checkbox; stateDescription = if (checked) "Ticked" else "Not ticked" }
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top,
    ) {
        Box(Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)).background(if (checked) c.green else c.inner), contentAlignment = Alignment.Center) {
            if (checked) Icon(Icons.Filled.Check, contentDescription = null, tint = c.onGreen, modifier = Modifier.size(16.dp))
        }
        Text(text, color = c.text, fontSize = 15.sp, modifier = Modifier.weight(1f))
    }
}

/** A card with an optional heading. */
@Composable
fun RdCard(modifier: Modifier = Modifier, heading: String? = null, content: @Composable () -> Unit) {
    val c = rd()
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.card).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (heading != null) Text(heading, color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        content()
    }
}

/** Secondary pill button: inner colour, text colour; 48dp. */
@Composable
fun RdSecondaryButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val c = rd()
    Box(
        modifier.height(48.dp).clip(RoundedCornerShape(24.dp)).background(c.inner).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (enabled) c.text else c.muted, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1) }
}

/** A text link, 44dp touch target, in the accent colour. */
@Composable
fun RdLink(text: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = rd()
    Box(modifier.height(44.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 4.dp), contentAlignment = Alignment.CenterStart) {
        Text(text, color = c.green, fontWeight = FontWeight.Bold, fontSize = 15.sp)
    }
}

/** A header with a Close button (44dp) used by full-screen forms. */
@Composable
fun RdFormHeader(title: String, subtitle: String?, onClose: () -> Unit) {
    val c = rd()
    Row(
        Modifier.fillMaxWidth().padding(start = 8.dp, end = 20.dp, top = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(22.dp)).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
            Icon(androidx.compose.material.icons.Icons.Filled.Close, contentDescription = "Close", tint = c.text)
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = c.text, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            if (subtitle != null) Text(subtitle, color = c.muted, fontSize = 13.sp, maxLines = 2)
        }
    }
}

/**
 * A "More" row: one line that opens and closes the secondary content under it. Closed by default, 48dp tall, announced
 * as a button with an Expanded or Collapsed state. Used instead of showing everything at once.
 */
@Composable
fun RdMore(title: String, modifier: Modifier = Modifier, startOpen: Boolean = false, content: @Composable () -> Unit) {
    val c = rd()
    var open by rememberSaveable { mutableStateOf(startOpen) }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp)).clickable { open = !open }
                .semantics(mergeDescendants = true) { role = Role.Button; stateDescription = if (open) "Expanded" else "Collapsed" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, color = c.green, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Text(if (open) "Hide" else "Show", color = c.muted, fontSize = 13.sp)
        }
        if (open) content()
    }
}
