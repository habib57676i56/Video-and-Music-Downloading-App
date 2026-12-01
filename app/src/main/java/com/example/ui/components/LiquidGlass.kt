package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.hypot

data class GlassNavDestination(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val badgeCount: Int = 0
)

/**
 * iOS-inspired Liquid Glass surface with translucent frosted fill, specular edge highlights,
 * guaranteed crisp contentColor, and tactile spring + long-press liquid drag physics.
 */
@Composable
fun LiquidGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(24.dp),
    tintColor: Color = MaterialTheme.colorScheme.surface,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    glassAlpha: Float? = null,
    borderWidth: Dp = 1.2.dp,
    enableLiquidDrag: Boolean = false,
    onClick: (() -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val isDarkSurface = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val resolvedAlpha = glassAlpha ?: if (isDarkSurface) 0.58f else 0.80f
    val haptics = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    var isLifted by remember { mutableStateOf(false) }
    var rawDragOffset by remember { mutableStateOf(Offset.Zero) }
    var totalDragTravel by remember { mutableFloatStateOf(0f) }

    val animatedOffset by animateOffsetAsState(
        targetValue = if (isLifted) rawDragOffset else Offset.Zero,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = if (isLifted) Spring.StiffnessHigh else Spring.StiffnessMediumLow
        ),
        label = "glass_drag_offset"
    )

    val animatedScale by animateFloatAsState(
        targetValue = when {
            isLifted -> 1.032f
            isPressed -> 0.978f
            else -> 1f
        },
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "glass_scale"
    )

    val animatedElevation by animateDpAsState(
        targetValue = if (isLifted) 22.dp else 6.dp,
        label = "glass_elevation"
    )

    val sheenTopAlpha = if (isDarkSurface) 0.16f else 0.45f
    val rimTopAlpha = if (isLifted) 0.72f else if (isDarkSurface) 0.40f else 0.85f
    val rimBottomAlpha = if (isDarkSurface) 0.10f else 0.25f

    val borderBrush = Brush.linearGradient(
        colors = listOf(
            Color.White.copy(alpha = rimTopAlpha),
            Color.White.copy(alpha = rimBottomAlpha),
            accentColor.copy(alpha = if (isLifted) 0.65f else 0.28f)
        )
    )

    val bodyGradient = Brush.linearGradient(
        colors = listOf(
            Color.White.copy(alpha = sheenTopAlpha),
            Color.White.copy(alpha = 0.02f),
            accentColor.copy(alpha = if (isLifted) 0.12f else 0.05f)
        )
    )

    Box(
        modifier = modifier
            .graphicsLayer {
                translationX = animatedOffset.x
                translationY = animatedOffset.y
                scaleX = animatedScale
                scaleY = animatedScale
                rotationZ = (animatedOffset.x / 48f).coerceIn(-2.5f, 2.5f)
            }
            .shadow(
                elevation = animatedElevation,
                shape = shape,
                ambientColor = accentColor.copy(alpha = 0.30f),
                spotColor = Color.Black.copy(alpha = 0.42f)
            )
            .clip(shape)
            .background(tintColor.copy(alpha = resolvedAlpha))
            .background(bodyGradient)
            .border(
                width = if (isLifted) borderWidth + 0.6.dp else borderWidth,
                brush = borderBrush,
                shape = shape
            )
            .then(
                if (enableLiquidDrag) {
                    Modifier.pointerInput(onLongPress) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                isLifted = true
                                totalDragTravel = 0f
                                rawDragOffset = Offset.Zero
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                totalDragTravel += hypot(dragAmount.x, dragAmount.y)
                                val nextX = (rawDragOffset.x + dragAmount.x * 0.52f).coerceIn(-120f, 120f)
                                val nextY = (rawDragOffset.y + dragAmount.y * 0.52f).coerceIn(-90f, 90f)
                                rawDragOffset = Offset(nextX, nextY)
                            },
                            onDragEnd = {
                                val wasStationaryTapHold = totalDragTravel < 28f
                                isLifted = false
                                rawDragOffset = Offset.Zero
                                if (wasStationaryTapHold) {
                                    onLongPress?.invoke()
                                }
                            },
                            onDragCancel = {
                                isLifted = false
                                rawDragOffset = Offset.Zero
                            }
                        )
                    }
                } else {
                    Modifier
                }
            )
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = onClick
                    )
                } else {
                    Modifier
                }
            )
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            content()
        }
    }
}

/**
 * Floating iOS Liquid Glass bottom dock pill.
 */
@Composable
fun LiquidGlassFloatingNavBar(
    items: List<GlassNavDestination>,
    currentRoute: String,
    onNavigate: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        LiquidGlassSurface(
            shape = RoundedCornerShape(34.dp),
            tintColor = MaterialTheme.colorScheme.surface,
            accentColor = MaterialTheme.colorScheme.primary,
            glassAlpha = if (isDark) 0.68f else 0.86f,
            borderWidth = 1.3.dp,
            modifier = Modifier
                .widthIn(max = 580.dp)
                .fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                items.forEach { item ->
                    val selected = currentRoute == item.route
                    val pillColor by animateColorAsState(
                        targetValue = if (selected) {
                            MaterialTheme.colorScheme.primary.copy(alpha = if (isDark) 0.24f else 0.16f)
                        } else {
                            Color.Transparent
                        },
                        label = "nav_pill_bg"
                    )
                    val contentTint by animateColorAsState(
                        targetValue = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
                        },
                        label = "nav_pill_tint"
                    )
                    val iconScale by animateFloatAsState(
                        targetValue = if (selected) 1.10f else 1.0f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMedium
                        ),
                        label = "nav_icon_scale"
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 52.dp)
                            .clip(RoundedCornerShape(28.dp))
                            .background(pillColor)
                            .then(
                                if (selected) {
                                    Modifier.border(
                                        width = 1.dp,
                                        brush = Brush.verticalGradient(
                                            listOf(
                                                Color.White.copy(alpha = if (isDark) 0.38f else 0.70f),
                                                MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
                                            )
                                        ),
                                        shape = RoundedCornerShape(28.dp)
                                    )
                                } else {
                                    Modifier
                                }
                            )
                            .clickable { onNavigate(item.route) }
                            .testTag("nav_${item.route}")
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            BadgedBox(
                                badge = {
                                    if (item.badgeCount > 0) {
                                        Badge(
                                            containerColor = MaterialTheme.colorScheme.primary,
                                            contentColor = MaterialTheme.colorScheme.onPrimary
                                        ) {
                                            Text("${item.badgeCount}")
                                        }
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                    contentDescription = item.label,
                                    tint = contentTint,
                                    modifier = Modifier
                                        .size(22.dp)
                                        .graphicsLayer {
                                            scaleX = iconScale
                                            scaleY = iconScale
                                        }
                                )
                            }
                            Text(
                                text = item.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = contentTint,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Translucent glass pill filter button with specular highlight.
 */
@Composable
fun LiquidGlassPillChip(
    label: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val accent = MaterialTheme.colorScheme.primary
    val bgColor by animateColorAsState(
        targetValue = if (selected) {
            accent.copy(alpha = if (isDark) 0.30f else 0.20f)
        } else {
            MaterialTheme.colorScheme.surface.copy(alpha = if (isDark) 0.52f else 0.72f)
        },
        label = "chip_bg"
    )
    val labelColor = if (selected) {
        if (isDark) Color.White else accent
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f)
    }

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(50))
            .background(bgColor)
            .border(
                width = if (selected) 1.3.dp else 1.dp,
                brush = Brush.linearGradient(
                    listOf(
                        if (selected) accent.copy(alpha = 0.85f) else Color.White.copy(alpha = if (isDark) 0.34f else 0.70f),
                        if (selected) Color.White.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.12f)
                    )
                ),
                shape = RoundedCornerShape(50)
            )
            .clickable(onClick = onClick)
            .testTag(tag)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = labelColor,
            maxLines = 1
        )
    }
}
