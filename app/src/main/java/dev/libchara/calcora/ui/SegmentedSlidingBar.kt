package dev.libchara.calcora.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun <T> SegmentedSlidingBar(
    items: List<T>,
    selectedItem: T,
    labelFor: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 32.dp,
    outerCornerRadius: Dp = 12.dp,
    innerCornerRadius: Dp = 10.dp
) {
    if (items.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current

    BoxWithConstraints(
        modifier = modifier
            .height(height)
            .clip(RoundedCornerShape(outerCornerRadius))
            .background(colors.surfaceVariant.copy(alpha = 0.45f))
            .padding(2.dp)
    ) {
        val segmentWidth = maxWidth / items.size
        val selectedIndex = items.indexOf(selectedItem).coerceAtLeast(0)
        val targetOffsetPx = with(density) { (segmentWidth * selectedIndex).toPx() }
        val indicatorOffsetPx by animateFloatAsState(
            targetValue = targetOffsetPx,
            animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
            label = "segmentedIndicatorPx"
        )

        Box(
            modifier = Modifier
                .graphicsLayer { translationX = indicatorOffsetPx }
                .width(segmentWidth)
                .fillMaxHeight()
                .clip(RoundedCornerShape(innerCornerRadius))
                .background(colors.primary)
        )

        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { item ->
                val selected = item == selectedItem
                val textColor by animateColorAsState(
                    targetValue = if (selected) colors.onPrimary else colors.onSurfaceVariant,
                    animationSpec = tween(150),
                    label = "segmentTextColor"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(innerCornerRadius))
                        .clickable { onSelect(item) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = labelFor(item),
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = textColor,
                        maxLines = 1
                    )
                }
            }
        }
    }
}
