package com.sakib.mymoviehouse.ui.components

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sakib.mymoviehouse.BuildConfig
import com.sakib.mymoviehouse.R
import com.sakib.mymoviehouse.ui.theme.GlassColors
import com.sakib.mymoviehouse.util.AppLinks

private data class DeveloperLinkItem(
    val label: String,
    @DrawableRes val iconRes: Int,
    val url: String,
)

/**
 * Flat About / Credits card rendered at the bottom of Settings.
 * Solid #1A1A1A fill, no gradient, no border, no shadow, no highlight lines.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AboutDeveloperCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current

    val versionName = remember(context) { readAppVersionName(context) }

    val portfolioLabel = stringResource(R.string.about_link_portfolio)
    val githubLabel = stringResource(R.string.about_link_github)
    val linkedinLabel = stringResource(R.string.about_link_linkedin)
    val instagramLabel = stringResource(R.string.about_link_instagram)
    val facebookLabel = stringResource(R.string.about_link_facebook)

    val links = remember(
        portfolioLabel,
        githubLabel,
        linkedinLabel,
        instagramLabel,
        facebookLabel,
    ) {
        buildList {
            add(DeveloperLinkItem(portfolioLabel, R.drawable.ic_portfolio, AppLinks.PORTFOLIO_URL))
            add(DeveloperLinkItem(githubLabel, R.drawable.ic_github, AppLinks.GITHUB_URL))
            add(DeveloperLinkItem(linkedinLabel, R.drawable.ic_linkedin, AppLinks.LINKEDIN_URL))
            add(DeveloperLinkItem(instagramLabel, R.drawable.ic_instagram, AppLinks.INSTAGRAM_URL))
            if (AppLinks.FACEBOOK_URL.isNotBlank()) {
                add(DeveloperLinkItem(facebookLabel, R.drawable.ic_facebook, AppLinks.FACEBOOK_URL))
            }
        }
    }

    val cardShape = RoundedCornerShape(24.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(GlassColors.SurfaceVariant, cardShape)
            .padding(horizontal = 20.dp, vertical = 18.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = stringResource(R.string.about_developer_header),
                color = GlassColors.TextTertiary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp,
                textAlign = TextAlign.Center,
            )

            Text(
                text = stringResource(R.string.about_developer_name),
                color = GlassColors.TextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
            )

            Text(
                text = stringResource(R.string.about_developer_subtitle),
                color = GlassColors.TextSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
            )

            Text(
                text = stringResource(R.string.about_version_format, versionName),
                color = GlassColors.TextTertiary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Normal,
                textAlign = TextAlign.Center,
            )

            Spacer(modifier = Modifier.height(10.dp))

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                links.forEach { item ->
                    FlatSocialLinkButton(
                        item = item,
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            openExternalUrlSafely(context, item.url)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun FlatSocialLinkButton(
    item: DeveloperLinkItem,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    Column(
        modifier = Modifier.width(64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                // Press feedback in the draw phase only: a soft white 10%
                // highlight, no scale bounce, no layout change.
                .graphicsLayer {
                    alpha = if (isPressed) 0.85f else 1f
                }
                .clip(CircleShape)
                .background(
                    if (isPressed) GlassColors.TextPrimary.copy(alpha = 0.10f) else GlassColors.SecondaryContainer,
                    CircleShape,
                )
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(id = item.iconRes),
                contentDescription = stringResource(R.string.about_link_cd_format, item.label),
                tint = GlassColors.TextSecondary,
                modifier = Modifier.size(22.dp),
            )
        }

        Text(
            text = item.label,
            color = GlassColors.TextSecondary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

private fun readAppVersionName(context: Context): String {
    val pkgVersion = runCatching {
        val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(0L),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0)
        }
        pkgInfo.versionName?.takeIf { it.isNotBlank() }
    }.getOrNull()
    return pkgVersion ?: BuildConfig.VERSION_NAME
}

private fun openExternalUrlSafely(context: Context, url: String) {
    val trimmed = url.trim()
    if (trimmed.isEmpty()) return
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
