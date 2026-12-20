package com.localflow.android.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.localflow.android.model.DiagnosticOutcome
import com.localflow.android.model.PackageState
import com.localflow.android.model.RuleStatus

enum class LfBannerKind { INFO, SUCCESS, WARNING, DANGER }

data class LfSelectOption(val value: String, val label: String, val supporting: String? = null)

@Composable
fun LfLogo(modifier: Modifier = Modifier, size: Dp = 40.dp) {
    Canvas(modifier = modifier.size(size)) {
        val corner = this.size.minDimension * 0.26f
        drawRoundRect(
            brush = LfBrandBrush,
            cornerRadius = CornerRadius(corner, corner),
        )
        val w = this.size.width
        val h = this.size.height
        val strokeWidth = w * 0.105f
        val path = Path().apply {
            moveTo(w * 0.69f, h * 0.30f)
            cubicTo(w * 0.60f, h * 0.22f, w * 0.34f, h * 0.21f, w * 0.32f, h * 0.38f)
            cubicTo(w * 0.30f, h * 0.52f, w * 0.70f, h * 0.47f, w * 0.69f, h * 0.62f)
            cubicTo(w * 0.68f, h * 0.80f, w * 0.40f, h * 0.79f, w * 0.30f, h * 0.70f)
        }
        drawPath(
            path = path,
            color = LfPalette.DarkGlyph,
            style = Stroke(width = strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
    }
}

@Composable
fun LfCard(
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(16.dp),
    onClick: (() -> Unit)? = null,
    highlighted: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val clickableModifier = if (onClick != null) {
        Modifier.clip(shape).clickable(onClick = onClick)
    } else {
        Modifier
    }
    Surface(
        modifier = modifier.then(clickableModifier),
        shape = shape,
        color = if (highlighted) LfPalette.SurfaceAlt else LfPalette.Surface,
        border = BorderStroke(1.dp, if (highlighted) LfPalette.Border else LfPalette.SoftBorder),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(modifier = Modifier.padding(padding), content = content)
    }
}

@Composable
fun LfSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = LfPalette.MainText,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = LfPalette.MutedText,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically, content = trailing)
        }
    }
}

@Composable
fun LfScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = LfPalette.MainText,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = LfPalette.MutedText,
                )
            }
        }
        if (actions != null) {
            Spacer(Modifier.width(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
        }
    }
}

@Composable
fun LfBadge(
    text: String,
    color: Color = LfPalette.PrimaryBlue,
    modifier: Modifier = Modifier,
    filled: Boolean = false,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = if (filled) color else color.copy(alpha = 0.13f),
        border = BorderStroke(1.dp, color.copy(alpha = if (filled) 1f else 0.35f)),
        tonalElevation = 0.dp,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.4.sp),
            color = if (filled) LfPalette.DarkGlyph else color,
            maxLines = 1,
        )
    }
}

fun statusColor(status: RuleStatus): Color = when (status) {
    RuleStatus.DISABLED -> LfPalette.FaintText
    RuleStatus.CONFIGURED -> LfPalette.PrimaryBlue
    RuleStatus.ROUTE_APPLIED -> LfPalette.Cyan
    RuleStatus.ROUTE_VERIFIED -> LfPalette.Cyan
    RuleStatus.CONNECTIVITY_VERIFIED -> LfPalette.Success
    RuleStatus.BLOCKED_OR_FAILED -> LfPalette.Danger
    RuleStatus.PLANNED -> LfPalette.Purple
}

fun outcomeColor(outcome: DiagnosticOutcome): Color = when (outcome) {
    DiagnosticOutcome.CONNECTIVITY_VERIFIED -> LfPalette.Success
    DiagnosticOutcome.BLOCKED_OR_FAILED -> LfPalette.Danger
    DiagnosticOutcome.ROUTE_APPLIED -> LfPalette.Cyan
    DiagnosticOutcome.CONFIGURED -> LfPalette.PrimaryBlue
}

fun packageStateColor(state: PackageState): Color = when (state) {
    PackageState.OK -> LfPalette.Success
    PackageState.CHANGED -> LfPalette.Warning
    PackageState.MISSING -> LfPalette.Danger
}

@Composable
fun StatusBadge(status: RuleStatus, modifier: Modifier = Modifier) {
    LfBadge(text = status.wire, color = statusColor(status), modifier = modifier)
}

@Composable
fun OutcomeBadge(outcome: DiagnosticOutcome, modifier: Modifier = Modifier) {
    LfBadge(text = outcome.wire, color = outcomeColor(outcome), modifier = modifier)
}

@Composable
fun LfPrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    icon: Painter? = null,
) {
    LfButtonSurface(
        text = text,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled && !loading,
        containerColor = LfPalette.PrimaryBlue,
        contentColor = Color.White,
        borderColor = null,
        icon = icon,
        loading = loading,
    )
}

@Composable
fun LfSecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: Painter? = null,
) {
    LfButtonSurface(
        text = text,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        containerColor = LfPalette.SurfaceAlt,
        contentColor = LfPalette.MainText,
        borderColor = LfPalette.Border,
        icon = icon,
        loading = false,
    )
}

@Composable
fun LfDangerButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: Painter? = null,
) {
    LfButtonSurface(
        text = text,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        containerColor = LfPalette.Danger.copy(alpha = 0.16f),
        contentColor = LfPalette.Danger,
        borderColor = LfPalette.Danger.copy(alpha = 0.45f),
        icon = icon,
        loading = false,
    )
}

@Composable
fun LfTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = LfPalette.PrimaryBlue,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            color = if (enabled) color else LfPalette.FaintText,
        )
    }
}

@Composable
private fun LfButtonSurface(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    containerColor: Color,
    contentColor: Color,
    borderColor: Color?,
    icon: Painter?,
    loading: Boolean,
) {
    val shape = RoundedCornerShape(10.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val background = if (enabled) containerColor else LfPalette.SurfaceAlt.copy(alpha = 0.7f)
    val content = if (enabled) contentColor else LfPalette.FaintText
    Surface(
        modifier = modifier
            .clip(shape)
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .semantics { contentDescription = text },
        shape = shape,
        color = background,
        border = borderColor?.let { BorderStroke(1.dp, if (enabled) it else LfPalette.SoftBorder) },
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(15.dp),
                    strokeWidth = 2.dp,
                    color = content,
                )
                Spacer(Modifier.width(8.dp))
            } else if (icon != null) {
                Icon(
                    painter = icon,
                    contentDescription = null,
                    tint = content,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = content,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun LfIconButton(
    icon: Painter,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = LfPalette.MutedText,
    background: Color = LfPalette.SurfaceAlt,
    borderColor: Color = LfPalette.SoftBorder,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        modifier = modifier
            .size(38.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
        shape = RoundedCornerShape(10.dp),
        color = background,
        border = BorderStroke(1.dp, borderColor),
        tonalElevation = 0.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painter = icon,
                contentDescription = contentDescription,
                tint = if (enabled) tint else LfPalette.FaintText,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
fun LfTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    error: String? = null,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    minLines: Int = 1,
    supportingText: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    leadingIcon: Painter? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        enabled = enabled,
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        isError = error != null,
        singleLine = singleLine,
        minLines = minLines,
        supportingText = when {
            error != null -> {
                { Text(error, color = LfPalette.Danger) }
            }
            supportingText != null -> {
                { Text(supportingText, color = LfPalette.MutedText) }
            }
            else -> null
        },
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        visualTransformation = visualTransformation,
        leadingIcon = leadingIcon?.let {
            {
                Icon(
                    painter = it,
                    contentDescription = null,
                    tint = LfPalette.MutedText,
                    modifier = Modifier.size(18.dp),
                )
            }
        },
        trailingIcon = trailingIcon,
        shape = RoundedCornerShape(10.dp),
        textStyle = MaterialTheme.typography.bodyLarge,
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = LfPalette.MainText,
            unfocusedTextColor = LfPalette.MainText,
            disabledTextColor = LfPalette.FaintText,
            focusedContainerColor = LfPalette.Input,
            unfocusedContainerColor = LfPalette.Input,
            disabledContainerColor = LfPalette.Surface,
            focusedBorderColor = LfPalette.PrimaryBlue,
            unfocusedBorderColor = LfPalette.Border,
            disabledBorderColor = LfPalette.SoftBorder,
            errorBorderColor = LfPalette.Danger,
            cursorColor = LfPalette.Cyan,
            focusedLabelColor = LfPalette.PrimaryBlue,
            unfocusedLabelColor = LfPalette.MutedText,
            focusedPlaceholderColor = LfPalette.FaintText,
            unfocusedPlaceholderColor = LfPalette.FaintText,
            errorLabelColor = LfPalette.Danger,
            errorSupportingTextColor = LfPalette.Danger,
        ),
    )
}

@Composable
fun LfSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
) {
    LfTextField(
        value = value,
        onValueChange = onValueChange,
        label = placeholder,
        modifier = modifier,
        leadingIcon = painterResource(R.drawable.ic_search),
        trailingIcon = if (value.isNotEmpty()) {
            {
                LfIconButton(
                    icon = painterResource(R.drawable.ic_close),
                    contentDescription = "Clear search",
                    onClick = { onValueChange("") },
                    modifier = Modifier.size(30.dp),
                    background = Color.Transparent,
                    borderColor = Color.Transparent,
                )
            }
        } else {
            null
        },
    )
}

@Composable
fun LfSelectField(
    label: String,
    selectedLabel: String,
    options: List<LfSelectOption>,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    supportingText: String? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = LfPalette.MutedText,
        )
        Spacer(Modifier.height(5.dp))
        Box {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(
                        enabled = enabled,
                        role = Role.DropdownList,
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = { expanded = true },
                    ),
                shape = RoundedCornerShape(10.dp),
                color = if (enabled) LfPalette.Input else LfPalette.Surface,
                border = BorderStroke(1.dp, LfPalette.Border),
                tonalElevation = 0.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = selectedLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (enabled) LfPalette.MainText else LfPalette.FaintText,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        painter = painterResource(R.drawable.ic_chevron_down),
                        contentDescription = null,
                        tint = LfPalette.MutedText,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                modifier = Modifier.background(LfPalette.SurfaceAlt),
            ) {
                options.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(
                                    text = option.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = LfPalette.MainText,
                                )
                                if (!option.supporting.isNullOrBlank()) {
                                    Text(
                                        text = option.supporting,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = LfPalette.MutedText,
                                    )
                                }
                            }
                        },
                        onClick = {
                            expanded = false
                            onSelect(option.value)
                        },
                    )
                }
            }
        }
        if (!supportingText.isNullOrBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = supportingText,
                style = MaterialTheme.typography.bodySmall,
                color = LfPalette.MutedText,
            )
        }
    }
}

@Composable
fun LfSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = Color.White,
            checkedTrackColor = LfPalette.PrimaryBlue,
            checkedBorderColor = LfPalette.PrimaryBlue,
            uncheckedThumbColor = LfPalette.MutedText,
            uncheckedTrackColor = LfPalette.Input,
            uncheckedBorderColor = LfPalette.Border,
            disabledCheckedTrackColor = LfPalette.DeepBlue.copy(alpha = 0.5f),
            disabledUncheckedTrackColor = LfPalette.SurfaceAlt,
        ),
    )
}

@Composable
fun LfBanner(
    text: String,
    kind: LfBannerKind,
    modifier: Modifier = Modifier,
    title: String? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val accent = when (kind) {
        LfBannerKind.INFO -> LfPalette.PrimaryBlue
        LfBannerKind.SUCCESS -> LfPalette.Success
        LfBannerKind.WARNING -> LfPalette.Warning
        LfBannerKind.DANGER -> LfPalette.Danger
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(accent.copy(alpha = 0.09f))
            .border(1.dp, accent.copy(alpha = 0.32f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            painter = painterResource(
                when (kind) {
                    LfBannerKind.DANGER, LfBannerKind.WARNING -> R.drawable.ic_warning
                    else -> R.drawable.ic_info
                },
            ),
            contentDescription = null,
            tint = accent,
            modifier = Modifier
                .padding(top = 1.dp)
                .size(16.dp),
        )
        Spacer(Modifier.width(9.dp))
        Column(modifier = Modifier.weight(1f)) {
            if (!title.isNullOrBlank()) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = accent,
                )
                Spacer(Modifier.height(2.dp))
            }
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = LfPalette.MainText,
            )
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(4.dp))
                LfTextButton(text = actionLabel, onClick = onAction, modifier = Modifier.padding(0.dp), color = accent)
            }
        }
    }
}

@Composable
fun LfEmptyState(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 28.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(LfPalette.SurfaceAlt)
                .border(1.dp, LfPalette.SoftBorder, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_info),
                contentDescription = null,
                tint = LfPalette.MutedText,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = LfPalette.MainText,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = LfPalette.MutedText,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(12.dp))
            LfSecondaryButton(text = actionLabel, onClick = onAction)
        }
    }
}

@Composable
fun LfInfoRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = LfPalette.MainText,
    monospace: Boolean = false,
    labelWidth: Dp? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = LfPalette.MutedText,
            modifier = if (labelWidth != null) Modifier.width(labelWidth) else Modifier.weight(0.42f),
        )
        Text(
            text = value,
            style = if (monospace) {
                MaterialTheme.typography.bodySmall.copy(fontFamily = LfMonoFamily)
            } else {
                MaterialTheme.typography.bodySmall
            },
            color = valueColor,
            modifier = Modifier.weight(0.58f),
        )
    }
}

@Composable
fun LfDivider(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(LfPalette.SoftBorder),
    )
}

@Composable
fun LfTabs(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(11.dp))
            .background(LfPalette.SurfaceAlt)
            .border(1.dp, LfPalette.SoftBorder, RoundedCornerShape(11.dp))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        tabs.forEachIndexed { index, title ->
            val selected = index == selectedIndex
            val interactionSource = remember { MutableInteractionSource() }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (selected) LfPalette.PrimaryBlue else Color.Transparent)
                    .clickable(
                        role = Role.Tab,
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = { onSelect(index) },
                    )
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = if (selected) Color.White else LfPalette.MutedText,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun LfFilterChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .clickable(
                role = Role.Tab,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
        shape = RoundedCornerShape(50),
        color = if (selected) LfPalette.PrimaryBlue.copy(alpha = 0.18f) else LfPalette.Surface,
        border = BorderStroke(1.dp, if (selected) LfPalette.PrimaryBlue.copy(alpha = 0.6f) else LfPalette.Border),
        tonalElevation = 0.dp,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
            color = if (selected) LfPalette.PrimaryBlue else LfPalette.MutedText,
            maxLines = 1,
        )
    }
}

@Composable
fun LfDialog(
    title: String,
    onDismiss: () -> Unit,
    confirmLabel: String,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    dismissLabel: String? = "Cancel",
    confirmEnabled: Boolean = true,
    destructive: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        containerColor = LfPalette.Surface,
        titleContentColor = LfPalette.MainText,
        textContentColor = LfPalette.MainText,
        title = {
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = LfPalette.MainText,
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = LfPalette.MutedText,
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                content = content,
            )
        },
        confirmButton = {
            if (destructive) {
                LfDangerButton(text = confirmLabel, onClick = onConfirm, enabled = confirmEnabled)
            } else {
                LfPrimaryButton(text = confirmLabel, onClick = onConfirm, enabled = confirmEnabled)
            }
        },
        dismissButton = dismissLabel?.let { label ->
            {
                LfTextButton(text = label, onClick = onDismiss, color = LfPalette.MutedText)
            }
        },
    )
}

@Composable
fun LfSelectableRow(
    title: String,
    subtitle: String? = null,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.55f)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) LfPalette.PrimaryBlue.copy(alpha = 0.10f) else Color.Transparent)
            .border(1.dp, if (selected) LfPalette.PrimaryBlue.copy(alpha = 0.4f) else LfPalette.SoftBorder, RoundedCornerShape(10.dp))
            .clickable(
                enabled = enabled,
                role = Role.RadioButton,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium, color = LfPalette.MainText)
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = LfPalette.MutedText)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

@Composable
fun LfLoadingState(modifier: Modifier = Modifier, label: String = "Loading…") {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 36.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 3.dp, color = LfPalette.PrimaryBlue)
        Spacer(Modifier.height(10.dp))
        Text(text = label, style = MaterialTheme.typography.bodySmall, color = LfPalette.MutedText)
    }
}
