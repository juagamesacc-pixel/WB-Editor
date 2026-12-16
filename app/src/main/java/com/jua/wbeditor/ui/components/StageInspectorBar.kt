package com.jua.wbeditor.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.jua.wbeditor.dsl.CursorStyle
import com.jua.wbeditor.dsl.OpPayload
import com.jua.wbeditor.dsl.TimelineOp
import java.util.Locale

private val inspectorSwatches = listOf(
    "#0F172A" to Color(0xFF0F172A),
    "#3B5BDB" to Color(0xFF3B5BDB),
    "#E03131" to Color(0xFFE03131),
    "#15803D" to Color(0xFF15803D),
    "#D97706" to Color(0xFFD97706),
    "#7C3AED" to Color(0xFF7C3AED)
)

@Composable
fun StageInspectorBar(
    selectedOp: TimelineOp,
    onDeselect: () -> Unit,
    onScaleDelta: (Float) -> Unit,
    onSetColor: (String) -> Unit,
    onDurationDeltaSec: (Float) -> Unit,
    onCycleHand: () -> Unit,
    onDeleteOp: () -> Unit,
    modifier: Modifier = Modifier
) {
    val durSec = ((selectedOp.endNs - selectedOp.startNs) / 1_000_000_000f).coerceAtLeast(0.1f)
    val handLabel = when (val p = selectedOp.payload) {
        is OpPayload.DrawSvg -> p.hand.dslName
        is OpPayload.DrawImage -> p.hand.dslName
        is OpPayload.Chart -> p.hand.dslName
        is OpPayload.Text -> p.hand.dslName
        is OpPayload.Callout -> p.hand.dslName
        is OpPayload.Connect -> p.hand.dslName
        is OpPayload.Card -> p.hand.dslName
        is OpPayload.Shape -> p.hand.dslName
        is OpPayload.Formula -> p.hand.dslName
        else -> CursorStyle.MARKER.dslName
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("stage_inspector_bar"),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.92f),
        tonalElevation = 3.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Selected ID chip + Clear
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Row(
                    modifier = Modifier.padding(start = 8.dp, end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "#${selectedOp.opId}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    IconButton(
                        onClick = onDeselect,
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("inspector_deselect_button")
                    ) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "Deselect element",
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }

            // Size / Scale +/- (for DrawSvg, DrawImage, Text)
            if (selectedOp.payload is OpPayload.DrawSvg ||
                selectedOp.payload is OpPayload.DrawImage ||
                selectedOp.payload is OpPayload.Text ||
                selectedOp.payload is OpPayload.Counter
            ) {
                InspectorPillGroup {
                    IconButton(
                        onClick = { onScaleDelta(-0.15f) },
                        modifier = Modifier.size(44.dp).testTag("inspector_scale_down")
                    ) {
                        Icon(Icons.Filled.Remove, contentDescription = "Shrink size", modifier = Modifier.size(16.dp))
                    }
                    Text(
                        text = if (selectedOp.payload is OpPayload.Text || selectedOp.payload is OpPayload.Counter) "Size" else "Scale",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    IconButton(
                        onClick = { onScaleDelta(0.15f) },
                        modifier = Modifier.size(44.dp).testTag("inspector_scale_up")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "Increase size", modifier = Modifier.size(16.dp))
                    }
                }
            }

            // Duration adjust
            InspectorPillGroup {
                IconButton(
                    onClick = { onDurationDeltaSec(-0.2f) },
                    modifier = Modifier.size(44.dp).testTag("inspector_dur_down")
                ) {
                    Icon(Icons.Filled.Remove, contentDescription = "Shorter duration", modifier = Modifier.size(16.dp))
                }
                Icon(Icons.Filled.Timer, contentDescription = null, modifier = Modifier.size(13.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(3.dp))
                Text(
                    text = String.format(Locale.US, "%.1fs", durSec),
                    style = MaterialTheme.typography.labelSmall
                )
                IconButton(
                    onClick = { onDurationDeltaSec(0.2f) },
                    modifier = Modifier.size(44.dp).testTag("inspector_dur_up")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = "Longer duration", modifier = Modifier.size(16.dp))
                }
            }

            // Color swatches (wrapped in 48dp accessible hit targets)
            if (selectedOp.payload !is OpPayload.DrawImage) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(0.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    inspectorSwatches.forEach { (hex, color) ->
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .clickable { onSetColor(hex) }
                                .testTag("inspector_color_$hex"),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(color)
                                    .border(1.5.dp, Color.White.copy(alpha = 0.75f), CircleShape)
                            )
                        }
                    }
                }
            }

            // Hand cursor switcher
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier
                    .height(44.dp)
                    .clip(MaterialTheme.shapes.small)
                    .clickable(onClick = onCycleHand)
                    .testTag("inspector_hand_cycle")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Filled.Draw, contentDescription = "Cycle drawing hand", modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(
                        text = handLabel.replaceFirstChar { it.uppercase() },
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }

            // Delete statement
            IconButton(
                onClick = onDeleteOp,
                modifier = Modifier.size(48.dp).testTag("inspector_delete_op")
            ) {
                Icon(
                    Icons.Filled.DeleteOutline,
                    contentDescription = "Delete element",
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
    }
}

@Composable
private fun InspectorPillGroup(content: @Composable () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surface
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            content()
        }
    }
}
