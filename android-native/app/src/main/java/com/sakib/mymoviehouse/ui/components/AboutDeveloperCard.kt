package com.sakib.mymoviehouse.ui.components

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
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
 * Raised neumorphic water-themed About / Credits card rendered at the bottom of Settings.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AboutDeveloperCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f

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
    val cardBrush = if (isDark) {
        Brush.verticalGradient(
            listOf(
                Color(0xFF14223B).copy(alpha = 0.78f),
                Color(0xFF0A1326).copy(alpha = 0.86f),
            )
        )
    } else {
        Brush.verticalGradient(
            listOf(
                Color(0xFFF0F6FC),
                Color(0xFFE1ECF8),
            )
        )
    }
    val cardBorderColor = if (isDark) {
        GlassColors.AccentCyan.copy(alpha = 0.26f)
    } else {
        Color.White.copy(alpha = 0.85f)
    }
    val topSpecular = if (isDark) GlassColors.GlassHighlight else Color.White.copy(alpha = 0.92f)
    val bottomRim = if (isDark) GlassColors.GlassBottomRim else Color(0xFFB3C6DC).copy(alpha = 0.65f)
    val outerShadowColor = if (isDark) GlassColors.Shadow else Color(0xFF9FB5CD)

    val headerColor = if (isDark) GlassColors.AccentCyan else Color(0xFF0284C7)
    val nameColor = if (isDark) GlassColors.TextPrimary else Color(0xFF0F172A)
    val subtitleColor = if (isDark) GlassColors.TextSecondary else Color(0xFF334155)
    val versionColor = if (isDark) GlassColors.TextTertiary else Color(0xFF64748B)
    val iconTint = if (isDark) GlassColors.AccentCyan else Color(0xFF0284C7)
    val buttonLabelColor = if (isDark) GlassColors.TextSecondary else Color(0xFF334155)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .shadow(
                elevation = 10.dp,
                shape = cardShape,
                ambientColor = outerShadowColor,
                spotColor = outerShadowColor,
            )
            .clip(cardShape)
            .background(cardBrush, cardShape)
            .border(BorderStroke(1.dp, cardBorderColor), cardShape)
            .drawWithContent {
                drawContent()
                drawLine(
                    color = topSpecular,
                    start = Offset(size.width * 0.06f, 0.75f),
                    end = Offset(size.width * 0.94f, 0.75f),
                    strokeWidth = 1.dp.toPx(),
                )
                drawLine(
                    color = bottomRim,
                    start = Offset(size.width * 0.08f, size.height - 0.75f),
                    end = Offset(size.width * 0.92f, size.height - 0.75f),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            .padding(horizontal = 20.dp, vertical = 18.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = stringResource(R.string.about_developer_header),
                color = headerColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp,
                textAlign = TextAlign.Center,
            )

            Text(
                text = stringResource(R.string.about_developer_name),
                color = nameColor,
                fontSize = 18.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
            )

            Text(
                text = stringResource(R.string.about_developer_subtitle),
                color = subtitleColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
            )

            Text(
                text = stringResource(R.string.about_version_format, versionName),
                color = versionColor,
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
                    NeumorphicSocialLinkButton(
                        item = item,
                        isDark = isDark,
                        iconTint = iconTint,
                        labelColor = buttonLabelColor,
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
private fun NeumorphicSocialLinkButton(
    item: DeveloperLinkItem,
    isDark: Boolean,
    iconTint: Color,
    labelColor: Color,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.94f else 1f,
        label = "social_btn_scale",
    )

    val raisedBrush = if (isDark) {
        Brush.verticalGradient(
            listOf(
                Color(0xFF1A2C4A),
                Color(0xFF0D172B),
            )
        )
    } else {
        Brush.verticalGradient(
            listOf(
                Color(0xFFF4F9FF),
                Color(0xFFDCE8F6),
            )
        )
    }

    val insetBrush = if (isDark) {
        Brush.verticalGradient(
            listOf(
                Color(0xFF080F1E),
                Color(0xFF13223A),
            )
        )
    } else {
        Brush.verticalGradient(
            listOf(
                Color(0xFFD2E1F2),
                Color(0xFFEEF5FD),
            )
        )
    }

    val outerShadow = if (isDark) Color.Black.copy(alpha = 0.65f) else Color(0xFF9EB5CC)
    val raisedBorder = if (isDark) GlassColors.GlassBorderBright else Color.White.copy(alpha = 0.9f)
    val insetBorder = if (isDark) Color.Black.copy(alpha = 0.7f) else Color(0xFFB5C8DC)
    val insetInnerGlow = if (isDark) GlassColors.AccentCyan.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.75f)
    val raisedTopGlow = if (isDark) Color.White.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.95f)

    Column(
        modifier = Modifier.width(64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .then(
                    if (isPressed) {
                        Modifier
                    } else {
                        Modifier.shadow(
                            elevation = 6.dp,
                            shape = CircleShape,
                            ambientColor = outerShadow,
                            spotColor = outerShadow,
                        )
                    }
                )
                .clip(CircleShape)
                .background(if (isPressed) insetBrush else raisedBrush, CircleShape)
                .border(
                    BorderStroke(1.dp, if (isPressed) insetBorder else raisedBorder),
                    CircleShape,
                )
                .drawWithContent {
                    drawContent()
                    val strokePx = 1.2.dp.toPx()
                    drawCircle(
                        color = if (isPressed) insetInnerGlow else raisedTopGlow,
                        radius = (size.minDimension / 2f) - strokePx,
                        style = Stroke(width = strokePx),
                    )
                }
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
                tint = iconTint,
                modifier = Modifier.size(22.dp),
            )
        }

        Text(
            text = item.label,
            color = labelColor,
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
