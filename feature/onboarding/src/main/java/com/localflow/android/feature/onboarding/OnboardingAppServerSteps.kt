package com.localflow.android.feature.onboarding

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import com.localflow.android.designsystem.LfBadge
import com.localflow.android.designsystem.LfBanner
import com.localflow.android.designsystem.LfBannerKind
import com.localflow.android.designsystem.LfCard
import com.localflow.android.designsystem.LfEmptyState
import com.localflow.android.designsystem.LfFilterChip
import com.localflow.android.designsystem.LfMonoFamily
import com.localflow.android.designsystem.LfPalette
import com.localflow.android.designsystem.LfPrimaryButton
import com.localflow.android.designsystem.LfSearchField
import com.localflow.android.designsystem.LfSecondaryButton
import com.localflow.android.designsystem.LfSelectableRow
import com.localflow.android.designsystem.LfTextButton
import com.localflow.android.designsystem.LfTextField
import com.localflow.android.model.InstalledApp
import com.localflow.android.model.ServerProtocol
import com.localflow.android.model.ServerTarget

@Composable
internal fun SharingAppStep(state: OnboardingUiState, viewModel: OnboardingViewModel) {
    val query = state.appQuery.trim()
    val apps = state.view.installedApps.filter { app ->
        query.isEmpty() ||
            app.label.contains(query, ignoreCase = true) ||
            app.packageName.contains(query, ignoreCase = true)
    }
    LaunchedEffect(state.view.installedApps) {
        viewModel.ensureIcons(state.view.installedApps.take(80).map { it.packageName })
    }
    StepScaffold(
        title = "Which app or server do you use to share files or media?",
        subtitle = "Select the application that hosts or shares content on your phone or local network. LocalFlow can help test whether its server is reachable through available network connections.",
        scrollable = false,
        footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LfSecondaryButton(
                    text = "Skip this step",
                    onClick = viewModel::next,
                    modifier = Modifier.weight(1f),
                )
                LfPrimaryButton(
                    text = "Continue",
                    onClick = viewModel::next,
                    modifier = Modifier.weight(1f),
                )
            }
        },
    ) {
        val selectedPackage = state.selectedAppPackage
        if (selectedPackage != null) {
            LfCard(modifier = Modifier.fillMaxWidth(), padding = PaddingValues(13.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(selectedPackage, state.icons[selectedPackage])
                    Spacer(Modifier.width(11.dp))
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = state.selectedAppLabel ?: selectedPackage,
                                style = MaterialTheme.typography.titleSmall,
                                color = LfPalette.MainText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Spacer(Modifier.width(6.dp))
                            LfBadge(text = "SELECTED", color = LfPalette.Success)
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = selectedPackage,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = LfMonoFamily),
                            color = LfPalette.MutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    LfTextButton(text = "Clear selection", onClick = viewModel::clearSharingApp, color = LfPalette.MutedText)
                }
            }
        }
        LfSearchField(
            value = state.appQuery,
            onValueChange = viewModel::setAppQuery,
            placeholder = "Search installed apps",
            modifier = Modifier.fillMaxWidth().testTag("setup_app_search"),
        )
        if (state.view.installedApps.isEmpty()) {
            LfCard(modifier = Modifier.fillMaxWidth()) {
                LfEmptyState(
                    title = "No applications visible",
                    message = "Android returned no launcher-visible applications. Package visibility rules or a restricted profile can hide apps; LocalFlow does not request QUERY_ALL_PACKAGES.",
                    actionLabel = "Refresh catalog",
                    onAction = viewModel::refreshCatalog,
                )
            }
        } else {
            Text(
                text = "${apps.size} of ${state.view.installedApps.size} apps shown",
                style = MaterialTheme.typography.labelSmall,
                color = LfPalette.FaintText,
            )
            LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                items(apps, key = { it.packageName }) { app ->
                    AppSelectRow(
                        app = app,
                        icon = state.icons[app.packageName],
                        selected = state.selectedAppPackage == app.packageName,
                        onClick = { viewModel.selectSharingApp(app.packageName, app.label) },
                    )
                }
            }
        }
        Text(
            text = "Selecting an application does not grant LocalFlow access to its private state or prove which network it uses. You can change this later in Setup Assistant.",
            style = MaterialTheme.typography.labelSmall,
            color = LfPalette.FaintText,
        )
    }
}

@Composable
private fun AppSelectRow(app: InstalledApp, icon: Bitmap?, selected: Boolean, onClick: () -> Unit) {
    LfSelectableRow(
        title = app.label,
        subtitle = app.packageName,
        selected = selected,
        onClick = onClick,
        trailing = { AppIcon(app.packageName, icon, size = 34) },
    )
}

@Composable
internal fun AppIcon(packageName: String, bitmap: Bitmap?, size: Int = 40) {
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(LfPalette.SurfaceAlt),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.size((size - 8).dp).clip(RoundedCornerShape(7.dp)),
            )
        } else {
            Text(
                text = packageName.substringAfterLast('.').take(1).uppercase().ifBlank { "?" },
                style = MaterialTheme.typography.titleSmall,
                color = LfPalette.MutedText,
            )
        }
    }
}

@Composable
internal fun ServerAddressStep(state: OnboardingUiState, viewModel: OnboardingViewModel) {
    val draft = state.serverDraft
    val showHostError = draft.host.isNotBlank()
    val showPortError = draft.portText.isNotBlank()
    StepScaffold(
        title = "Where is your shared server?",
        subtitle = "Enter the address the server listens on. LocalFlow does not invent an address or assume a standard port.",
        footer = {
            LfPrimaryButton(
                text = if (state.activeTarget == null) "Test connection" else "Save and test connection",
                onClick = viewModel::saveServerAndContinue,
                enabled = state.canContinue,
                modifier = Modifier.fillMaxWidth().testTag("setup_server_continue"),
            )
        },
    ) {
        state.message?.let { message ->
            LfBanner(text = message, kind = LfBannerKind.WARNING)
        }
        if (state.onboarding.serverTargets.isNotEmpty()) {
            LfCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Saved servers",
                    style = MaterialTheme.typography.titleSmall,
                    color = LfPalette.MainText,
                )
                Spacer(Modifier.height(6.dp))
                state.onboarding.serverTargets.forEach { target ->
                    SavedTargetRow(
                        target = target,
                        selected = state.activeTarget?.id == target.id,
                        onUse = { viewModel.selectTarget(target) },
                        onEdit = { viewModel.editTarget(target) },
                        onDelete = { viewModel.deleteTarget(target) },
                    )
                }
                Spacer(Modifier.height(4.dp))
                LfTextButton(text = "Add another server", onClick = viewModel::newTarget)
            }
        }
        LfCard(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = if (state.editingTargetId == null) "New server" else "Edit server",
                style = MaterialTheme.typography.titleSmall,
                color = LfPalette.MainText,
            )
            Spacer(Modifier.height(8.dp))
            LfTextField(
                value = draft.host,
                onValueChange = { value -> viewModel.updateDraft { it.copy(host = value) } },
                label = "Server IP address or hostname",
                placeholder = "192.168.1.100",
                error = state.serverValidation.hostError?.takeIf { showHostError },
                supportingText = "IPv4, IPv6, or a hostname. DNS is only resolved during the test.",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth().testTag("setup_server_host"),
            )
            Spacer(Modifier.height(8.dp))
            LfTextField(
                value = draft.portText,
                onValueChange = { value ->
                    if (value.length <= 5 && value.all { it in '0'..'9' }) {
                        viewModel.updateDraft { it.copy(portText = value) }
                    }
                },
                label = "Port",
                placeholder = "8096",
                error = state.serverValidation.portError?.takeIf { showPortError },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth().testTag("setup_server_port"),
            )
            Spacer(Modifier.height(8.dp))
            LfTextField(
                value = draft.displayName,
                onValueChange = { value -> viewModel.updateDraft { it.copy(displayName = value) } },
                label = "Display name (optional)",
                placeholder = "Media server",
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Protocol (optional)",
                style = MaterialTheme.typography.labelMedium,
                color = LfPalette.MutedText,
            )
            Spacer(Modifier.height(5.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ServerProtocol.entries.forEach { protocol ->
                    LfFilterChip(
                        text = protocol.label,
                        selected = draft.protocol == protocol,
                        onClick = { viewModel.setProtocol(protocol) },
                    )
                }
            }
        }
        Text(
            text = "The port must be the one your server actually listens on. LocalFlow tests a plain TCP connection to this address and port.",
            style = MaterialTheme.typography.labelSmall,
            color = LfPalette.FaintText,
        )
    }
}

@Composable
private fun SavedTargetRow(
    target: ServerTarget,
    selected: Boolean,
    onUse: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    LfSelectableRow(
        title = target.displayLabel,
        subtitle = target.endpointLabel,
        selected = selected,
        onClick = onUse,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LfTextButton(text = "Edit", onClick = onEdit)
                LfTextButton(text = "Delete", onClick = onDelete, color = LfPalette.Danger)
            }
        },
    )
    Spacer(Modifier.height(4.dp))
}
