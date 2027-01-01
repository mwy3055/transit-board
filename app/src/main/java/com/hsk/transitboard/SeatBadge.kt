package com.hsk.transitboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val seatBadgeHeight = 18.dp

@Composable
internal fun SeatBadgeRow(content: @Composable () -> Unit) {
    FlowRow(
        modifier = Modifier.semantics(mergeDescendants = true) {},
        itemVerticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        content()
    }
}

@Composable
internal fun SeatBadge(count: Int, compact: Boolean = false) {
    val full = count == 0
    val bounds = if (compact) {
        Modifier.size(36.dp, seatBadgeHeight)
    } else {
        Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
    }
    Box(
        Modifier.background(if (full) Color(0xFFFFE7E5) else Color(0xFFDCF5EC), RoundedCornerShape(6.dp))
            .then(bounds),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = if (compact) "${count}석" else "잔여 ${count}석",
            style = TextStyle(
                color = if (full) Color(0xFF9B2920) else Color(0xFF095D49),
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            ),
            autoSize = TextAutoSize.StepBased(minFontSize = if (compact) 5.sp else 8.sp, maxFontSize = 12.sp),
            maxLines = 1,
        )
    }
}
