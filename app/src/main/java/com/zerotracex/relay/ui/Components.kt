package com.zerotracex.relay.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zerotracex.relay.ui.theme.LocalRelayColors

@Composable
fun Dot(color: Color, size: Dp = 8.dp, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(color)
    )
}

@Composable
fun Hairline(modifier: Modifier = Modifier, color: Color? = null) {
    val c = LocalRelayColors.current
    Box(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(color ?: c.hairline)
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    val c = LocalRelayColors.current
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = c.inkSecondary,
        modifier = modifier.padding(top = 28.dp, bottom = 8.dp),
    )
}

@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: RelayIcon? = null,
    loading: Boolean = false,
) {
    val c = LocalRelayColors.current
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        modifier = modifier.height(52.dp),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 20.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = c.accentFill,
            contentColor = c.onAccentFill,
            disabledContainerColor = c.hairlineStrong.copy(alpha = 0.35f),
            disabledContentColor = c.inkMuted,
        ),
    ) {
        if (icon != null) {
            LineIcon(icon, size = 18.dp)
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = if (loading) "Starting…" else text,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: RelayIcon? = null,
) {
    val c = LocalRelayColors.current
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
        border = BorderStroke(1.dp, if (enabled) c.hairlineStrong else c.hairline),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = Color.Transparent,
            contentColor = c.ink,
            disabledContentColor = c.inkMuted,
        ),
    ) {
        if (icon != null) {
            LineIcon(icon, size = 18.dp, tint = if (enabled) c.inkSecondary else c.inkMuted)
            Spacer(Modifier.width(8.dp))
        }
        Text(text = text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun TextAction(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: RelayIcon? = null,
    tint: Color? = null,
    enabled: Boolean = true,
) {
    val c = LocalRelayColors.current
    val content = tint ?: c.inkSecondary
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
        colors = ButtonDefaults.textButtonColors(
            contentColor = content,
            disabledContentColor = c.inkMuted.copy(alpha = 0.6f),
        ),
    ) {
        if (icon != null) {
            LineIcon(icon, size = 18.dp, tint = if (enabled) content else c.inkMuted.copy(alpha = 0.6f))
            Spacer(Modifier.width(6.dp))
        }
        Text(text = text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun RelayCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    borderColor: Color? = null,
    container: Color? = null,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = LocalRelayColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = container ?: c.raised,
        border = BorderStroke(1.dp, borderColor ?: c.hairline),
    ) {
        Column(
            modifier = Modifier
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(contentPadding),
            content = content,
        )
    }
}

@Composable
fun NoteRow(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    icon: RelayIcon? = null,
    iconTint: Color? = null,
    titleColor: Color? = null,
) {
    val c = LocalRelayColors.current
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        if (icon != null) {
            LineIcon(
                icon = icon,
                size = 18.dp,
                tint = iconTint ?: c.inkSecondary,
                modifier = Modifier.padding(top = 1.dp),
            )
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = titleColor ?: c.ink,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = c.inkSecondary,
            )
        }
    }
}

@Composable
fun relayFieldColors(): TextFieldColors {
    val c = LocalRelayColors.current
    return OutlinedTextFieldDefaults.colors(
        focusedTextColor = c.ink,
        unfocusedTextColor = c.ink,
        disabledTextColor = c.inkMuted,
        focusedContainerColor = c.raised,
        unfocusedContainerColor = c.raised,
        disabledContainerColor = c.raised,
        cursorColor = c.accent,
        focusedBorderColor = c.accent,
        unfocusedBorderColor = c.hairlineStrong,
        disabledBorderColor = c.hairline,
        errorBorderColor = c.danger,
        errorCursorColor = c.danger,
        focusedLabelColor = c.accent,
        unfocusedLabelColor = c.inkMuted,
        focusedPlaceholderColor = c.inkMuted,
        unfocusedPlaceholderColor = c.inkMuted,
        focusedSupportingTextColor = c.inkMuted,
        unfocusedSupportingTextColor = c.inkMuted,
        errorSupportingTextColor = c.danger,
    )
}

@Composable
fun relaySwitchColors(): SwitchColors {
    val c = LocalRelayColors.current
    return SwitchDefaults.colors(
        checkedThumbColor = c.onAccentFill,
        checkedTrackColor = c.accentFill,
        checkedBorderColor = c.accentFill,
        uncheckedThumbColor = c.inkMuted,
        uncheckedTrackColor = c.raised,
        uncheckedBorderColor = c.hairlineStrong,
    )
}

@Composable
fun IconAction(
    icon: RelayIcon,
    label: String,
    onClick: () -> Unit,
    tint: Color? = null,
    modifier: Modifier = Modifier,
) {
    val c = LocalRelayColors.current
    androidx.compose.material3.IconButton(
        onClick = onClick,
        modifier = modifier.semantics {
            contentDescription = label
            role = Role.Button
        },
    ) {
        LineIcon(icon, tint = tint ?: c.inkSecondary, size = 20.dp)
    }
}
