package com.orgista.openpanel

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun NativeSetupBrand(iconSize: Dp = 40.dp, textSize: TextUnit = 36.sp) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.clearAndSetSemantics { contentDescription = "OpenPanel by Orgista" }) {
        Canvas(Modifier.size(iconSize)) {
            withTransform({ scale(size.width / 36f, size.height / 36f, pivot = Offset.Zero) }) {
                val panel = Color(0xFFE2E8F0)
                drawRect(panel, Offset(1f, 1f), Size(16f, 16f))
                drawRect(panel, Offset(1f, 19f), Size(16f, 16f))
                drawRect(panel, Offset(19f, 19f), Size(16f, 16f))
                val open = Path().apply {
                    moveTo(19f, 17f)
                    lineTo(19f, 1f)
                    arcTo(Rect(3f, 1f, 35f, 33f), -90f, 90f, false)
                    close()
                }
                drawPath(open, Brush.linearGradient(listOf(Color(0xFF7DD3FC), Color(0xFF3B82F6)), Offset(19f, 1f), Offset(35f, 17f)))
            }
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("OpenPanel", color = Color(0xFFF5F5F5), fontSize = textSize, fontWeight = FontWeight.Bold,
                letterSpacing = (-.9).sp, modifier = Modifier.alignByBaseline())
            Text("BY ORGISTA™", color = Color(0xFF858585), fontSize = 9.6.sp, fontWeight = FontWeight.Medium,
                letterSpacing = .96.sp, modifier = Modifier.alignByBaseline())
        }
    }
}
