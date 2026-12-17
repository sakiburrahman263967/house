package com.sakib.mymoviehouse.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.sakib.mymoviehouse.ui.theme.AccentPillButton
import com.sakib.mymoviehouse.ui.theme.GlassCard
import com.sakib.mymoviehouse.ui.theme.GlassColors
import com.sakib.mymoviehouse.ui.theme.GlassPillButton
import com.sakib.mymoviehouse.update.AppUpdateLogic
import com.sakib.mymoviehouse.update.UpdateUiState

@Composable
fun AppUpdateDialogHost(
    state: UpdateUiState,
    onUpdateNow: () -> Unit,
    onLater: () -> Unit,
    onCancelDownload: () -> Unit,
    onRetryDownload: () -> Unit,
    onRequestInstall: () -> Unit,
    onOpenInstallSettings: () -> Unit,
) {
    if (state is UpdateUiState.Idle || state is UpdateUiState.Checking) return

    if (state is UpdateUiState.ReadyToInstall) {
        LaunchedEffect(state.apkFile.absolutePath, state.release.tagName) {
            onRequestInstall()
        }
    }

    val isDownloading = state is UpdateUiState.Downloading

    Dialog(
        onDismissRequest = {
            if (!isDownloading) onLater()
        },
        properties = DialogProperties(
            dismissOnBackPress = !isDownloading,
            dismissOnClickOutside = !isDownloading,
            usePlatformDefaultWidth = true,
        ),
    ) {
        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            contentPadding = 20.dp,
            borderColor = GlassColors.GlassBorderBright,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (state) {
                    is UpdateUiState.Available -> {
                        Text(
                            text = "Update available v${state.release.version.toDisplayString()}",
                            color = GlassColors.TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                        val sizeText = if (state.asset.sizeBytes > 0L) {
                            " • ${AppUpdateLogic.formatBytes(state.asset.sizeBytes)}"
                        } else {
                            ""
                        }
                        Text(
                            text = "${state.asset.name}$sizeText",
                            color = GlassColors.TextTertiary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        if (state.release.releaseNotes.isNotBlank()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 220.dp)
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                Text(
                                    text = state.release.releaseNotes,
                                    color = GlassColors.TextSecondary,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            GlassPillButton(onClick = onLater) {
                                Text(
                                    text = "Later",
                                    color = GlassColors.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                )
                            }
                            AccentPillButton(onClick = onUpdateNow) {
                                Text(
                                    text = "Update now",
                                    color = GlassColors.Black,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }

                    is UpdateUiState.Downloading -> {
                        Text(
                            text = "Downloading v${state.release.version.toDisplayString()}",
                            color = GlassColors.TextPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                        if (state.totalBytes > 0L) {
                            LinearProgressIndicator(
                                progress = { (state.progressPercent / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp),
                                color = GlassColors.Accent,
                                trackColor = GlassColors.SurfaceVariant,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "${AppUpdateLogic.formatBytes(state.downloadedBytes)} / ${AppUpdateLogic.formatBytes(state.totalBytes)}",
                                    color = GlassColors.TextSecondary,
                                    fontSize = 12.sp,
                                )
                                Text(
                                    text = "${state.progressPercent}%",
                                    color = GlassColors.TextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp),
                                color = GlassColors.Accent,
                                trackColor = GlassColors.SurfaceVariant,
                            )
                            Text(
                                text = "${AppUpdateLogic.formatBytes(state.downloadedBytes)} downloaded...",
                                color = GlassColors.TextSecondary,
                                fontSize = 12.sp,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            GlassPillButton(onClick = onCancelDownload) {
                                Text(
                                    text = "Cancel",
                                    color = GlassColors.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }

                    is UpdateUiState.ReadyToInstall -> {
                        Text(
                            text = "Ready to install v${state.release.version.toDisplayString()}",
                            color = GlassColors.TextPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                        Text(
                            text = "Opening the Android installer. Your settings, downloads, and watch history will be kept.",
                            color = GlassColors.TextSecondary,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                        ) {
                            GlassPillButton(onClick = onLater) {
                                Text(
                                    text = "Later",
                                    color = GlassColors.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                )
                            }
                            AccentPillButton(onClick = onRequestInstall) {
                                Text(
                                    text = "Install",
                                    color = GlassColors.Black,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }

                    is UpdateUiState.NeedsInstallPermission -> {
                        Text(
                            text = "Allow app installs",
                            color = GlassColors.TextPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                        Text(
                            text = "Enable \"Install unknown apps\" for MyMovieHouse in system settings, then return here to install v${state.release.version.toDisplayString()}.",
                            color = GlassColors.TextSecondary,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                        ) {
                            GlassPillButton(onClick = onLater) {
                                Text(
                                    text = "Later",
                                    color = GlassColors.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                )
                            }
                            AccentPillButton(onClick = onOpenInstallSettings) {
                                Text(
                                    text = "Open settings",
                                    color = GlassColors.Black,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }

                    is UpdateUiState.Error -> {
                        Text(
                            text = "Update failed",
                            color = GlassColors.TextPrimary,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                        Text(
                            text = state.message,
                            color = GlassColors.Rose,
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                        ) {
                            GlassPillButton(onClick = onLater) {
                                Text(
                                    text = "Later",
                                    color = GlassColors.TextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                )
                            }
                            AccentPillButton(onClick = onRetryDownload) {
                                Text(
                                    text = "Retry",
                                    color = GlassColors.Black,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }

                    UpdateUiState.Idle, UpdateUiState.Checking -> Unit
                }
            }
        }
    }
}
