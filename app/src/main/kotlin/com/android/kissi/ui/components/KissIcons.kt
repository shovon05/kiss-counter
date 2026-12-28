package com.android.kissi.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object KissIcons {

    val Heart: ImageVector by lazy {
        ImageVector.Builder("Heart", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 21.35f)
                lineTo(10.55f, 20.03f)
                curveTo(5.4f, 15.36f, 2f, 12.28f, 2f, 8.5f)
                curveTo(2f, 5.42f, 4.42f, 3f, 7.5f, 3f)
                curveTo(9.24f, 3f, 10.91f, 3.81f, 12f, 5.09f)
                curveTo(13.09f, 3.81f, 14.76f, 3f, 16.5f, 3f)
                curveTo(19.58f, 3f, 22f, 5.42f, 22f, 8.5f)
                curveTo(22f, 12.28f, 18.6f, 15.36f, 13.45f, 20.04f)
                lineTo(12f, 21.35f)
                close()
            }
        }.build()
    }

    val Mic: ImageVector by lazy {
        ImageVector.Builder("Mic", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 3f)
                arcTo(3f, 3f, 0f, false, true, 15f, 6f)
                lineTo(15f, 11f)
                arcTo(3f, 3f, 0f, false, true, 9f, 11f)
                lineTo(9f, 6f)
                arcTo(3f, 3f, 0f, false, true, 12f, 3f)
                close()
                moveTo(5f, 11f)
                arcTo(7f, 7f, 0f, false, false, 19f, 11f)
                moveTo(12f, 18f)
                lineTo(12f, 21f)
                moveTo(8.5f, 21f)
                lineTo(15.5f, 21f)
            }
        }.build()
    }

    val Library: ImageVector by lazy {
        ImageVector.Builder("Library", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 10f)
                lineTo(4f, 14f)
                moveTo(8f, 6f)
                lineTo(8f, 18f)
                moveTo(12f, 4f)
                lineTo(12f, 20f)
                moveTo(16f, 8f)
                lineTo(16f, 16f)
                moveTo(20f, 10f)
                lineTo(20f, 14f)
            }
        }.build()
    }

    val Settings: ImageVector by lazy {
        ImageVector.Builder("Settings", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 15f)
                arcTo(3f, 3f, 0f, true, true, 12f, 9f)
                arcTo(3f, 3f, 0f, true, true, 12f, 15f)
                close()
                moveTo(19.4f, 15f)
                arcTo(1.65f, 1.65f, 0f, false, false, 19.73f, 16.82f)
                lineTo(19.79f, 16.88f)
                arcTo(2f, 2f, 0f, true, true, 16.96f, 19.71f)
                lineTo(16.9f, 19.65f)
                arcTo(1.65f, 1.65f, 0f, false, false, 15.08f, 19.32f)
                arcTo(1.65f, 1.65f, 0f, false, false, 14f, 20.83f)
                lineTo(14f, 21f)
                arcTo(2f, 2f, 0f, true, true, 10f, 21f)
                lineTo(10f, 20.91f)
                arcTo(1.65f, 1.65f, 0f, false, false, 8.92f, 19.4f)
                arcTo(1.65f, 1.65f, 0f, false, false, 7.1f, 19.73f)
                lineTo(7.04f, 19.79f)
                arcTo(2f, 2f, 0f, true, true, 4.21f, 16.96f)
                lineTo(4.27f, 16.9f)
                arcTo(1.65f, 1.65f, 0f, false, false, 4.6f, 15.08f)
                arcTo(1.65f, 1.65f, 0f, false, false, 3.09f, 14f)
                lineTo(3f, 14f)
                arcTo(2f, 2f, 0f, true, true, 3f, 10f)
                lineTo(3.09f, 10f)
                arcTo(1.65f, 1.65f, 0f, false, false, 4.6f, 8.92f)
                arcTo(1.65f, 1.65f, 0f, false, false, 4.27f, 7.1f)
                lineTo(4.21f, 7.04f)
                arcTo(2f, 2f, 0f, true, true, 7.04f, 4.21f)
                lineTo(7.1f, 4.27f)
                arcTo(1.65f, 1.65f, 0f, false, false, 8.92f, 4.6f)
                lineTo(9f, 4.6f)
                arcTo(1.65f, 1.65f, 0f, false, false, 10f, 3.09f)
                lineTo(10f, 3f)
                arcTo(2f, 2f, 0f, true, true, 14f, 3f)
                lineTo(14f, 3.09f)
                arcTo(1.65f, 1.65f, 0f, false, false, 15.08f, 4.6f)
                arcTo(1.65f, 1.65f, 0f, false, false, 16.9f, 4.27f)
                lineTo(16.96f, 4.21f)
                arcTo(2f, 2f, 0f, true, true, 19.79f, 7.04f)
                lineTo(19.73f, 7.1f)
                arcTo(1.65f, 1.65f, 0f, false, false, 19.4f, 8.92f)
                lineTo(19.4f, 9f)
                arcTo(1.65f, 1.65f, 0f, false, false, 20.91f, 10f)
                lineTo(21f, 10f)
                arcTo(2f, 2f, 0f, true, true, 21f, 14f)
                lineTo(20.91f, 14f)
                arcTo(1.65f, 1.65f, 0f, false, false, 19.4f, 15f)
                close()
            }
        }.build()
    }

    val Play: ImageVector by lazy {
        ImageVector.Builder("Play", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(8f, 5.5f)
                lineTo(19f, 12f)
                lineTo(8f, 18.5f)
                close()
            }
        }.build()
    }

    val Pause: ImageVector by lazy {
        ImageVector.Builder("Pause", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(7f, 5f)
                lineTo(10.5f, 5f)
                lineTo(10.5f, 19f)
                lineTo(7f, 19f)
                close()
                moveTo(13.5f, 5f)
                lineTo(17f, 5f)
                lineTo(17f, 19f)
                lineTo(13.5f, 19f)
                close()
            }
        }.build()
    }

    val Stop: ImageVector by lazy {
        ImageVector.Builder("Stop", 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(6.5f, 6.5f)
                lineTo(17.5f, 6.5f)
                lineTo(17.5f, 17.5f)
                lineTo(6.5f, 17.5f)
                close()
            }
        }.build()
    }

    val Share: ImageVector by lazy {
        ImageVector.Builder("Share", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(18f, 8f)
                arcTo(3f, 3f, 0f, true, true, 18f, 2f)
                arcTo(3f, 3f, 0f, true, true, 18f, 8f)
                close()
                moveTo(6f, 15f)
                arcTo(3f, 3f, 0f, true, true, 6f, 9f)
                arcTo(3f, 3f, 0f, true, true, 6f, 15f)
                close()
                moveTo(18f, 22f)
                arcTo(3f, 3f, 0f, true, true, 18f, 16f)
                arcTo(3f, 3f, 0f, true, true, 18f, 22f)
                close()
                moveTo(8.59f, 13.51f)
                lineTo(15.42f, 17.49f)
                moveTo(15.41f, 6.51f)
                lineTo(8.59f, 10.49f)
            }
        }.build()
    }

    val Edit: ImageVector by lazy {
        ImageVector.Builder("Edit", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 20f)
                lineTo(21f, 20f)
                moveTo(16.5f, 3.5f)
                arcTo(2.12f, 2.12f, 0f, false, true, 19.5f, 6.5f)
                lineTo(7f, 19f)
                lineTo(3f, 20f)
                lineTo(4f, 16f)
                lineTo(16.5f, 3.5f)
                close()
            }
        }.build()
    }

    val Delete: ImageVector by lazy {
        ImageVector.Builder("Delete", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 7f)
                lineTo(20f, 7f)
                moveTo(9f, 7f)
                lineTo(9f, 4f)
                lineTo(15f, 4f)
                lineTo(15f, 7f)
                moveTo(6f, 7f)
                lineTo(7f, 20f)
                lineTo(17f, 20f)
                lineTo(18f, 7f)
                moveTo(10f, 11f)
                lineTo(10f, 16f)
                moveTo(14f, 11f)
                lineTo(14f, 16f)
            }
        }.build()
    }

    val Check: ImageVector by lazy {
        ImageVector.Builder("Check", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.4f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5f, 12.5f)
                lineTo(10f, 17.5f)
                lineTo(19f, 7f)
            }
        }.build()
    }

    val Close: ImageVector by lazy {
        ImageVector.Builder("Close", 24.dp, 24.dp, 24f, 24f).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(6f, 6f)
                lineTo(18f, 18f)
                moveTo(18f, 6f)
                lineTo(6f, 18f)
            }
        }.build()
    }
}
