package com.stemsolo.app.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object StudioIcons {

    val Play: ImageVector by lazy {
        icon("Play") {
            path(fill = SolidColor(Color.White)) {
                moveTo(8f, 5.5f)
                lineTo(19f, 12f)
                lineTo(8f, 18.5f)
                close()
            }
        }
    }

    val Pause: ImageVector by lazy {
        icon("Pause") {
            path(fill = SolidColor(Color.White)) {
                moveTo(6.5f, 5f)
                horizontalLineTo(10.5f)
                verticalLineTo(19f)
                horizontalLineTo(6.5f)
                close()
                moveTo(13.5f, 5f)
                horizontalLineTo(17.5f)
                verticalLineTo(19f)
                horizontalLineTo(13.5f)
                close()
            }
        }
    }

    val MusicNote: ImageVector by lazy {
        icon("MusicNote") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(9f, 18f)
                verticalLineTo(5f)
                lineTo(20f, 3f)
                verticalLineTo(16f)
            }
            path(fill = SolidColor(Color.White)) {
                moveTo(6.5f, 18f)
                arcTo(2.5f, 2.5f, 0f, true, true, 11.5f, 18f)
                arcTo(2.5f, 2.5f, 0f, true, true, 6.5f, 18f)
                moveTo(17.5f, 16f)
                arcTo(2.5f, 2.5f, 0f, true, true, 22.5f, 16f)
                arcTo(2.5f, 2.5f, 0f, true, true, 17.5f, 16f)
            }
        }
    }

    val Instruments: ImageVector by lazy {
        icon("Instruments") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                // Equalizer / instrument wave bars
                moveTo(4f, 10f); verticalLineTo(14f)
                moveTo(8f, 6f); verticalLineTo(18f)
                moveTo(12f, 3f); verticalLineTo(21f)
                moveTo(16f, 7f); verticalLineTo(17f)
                moveTo(20f, 10f); verticalLineTo(14f)
            }
        }
    }

    val Vocals: ImageVector by lazy {
        icon("Vocals") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                // Studio microphone
                moveTo(12f, 3f)
                arcTo(3f, 3f, 0f, false, true, 15f, 6f)
                verticalLineTo(11f)
                arcTo(3f, 3f, 0f, false, true, 9f, 11f)
                verticalLineTo(6f)
                arcTo(3f, 3f, 0f, false, true, 12f, 3f)
                moveTo(6f, 11f)
                arcTo(6f, 6f, 0f, false, false, 18f, 11f)
                moveTo(12f, 17f)
                verticalLineTo(21f)
                moveTo(8.5f, 21f)
                horizontalLineTo(15.5f)
            }
        }
    }

    val Upload: ImageVector by lazy {
        icon("Upload") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 16f); verticalLineTo(4f)
                moveTo(7f, 9f); lineTo(12f, 4f); lineTo(17f, 9f)
                moveTo(4f, 17f); verticalLineTo(19f); arcTo(1f, 1f, 0f, false, false, 5f, 20f)
                horizontalLineTo(19f); arcTo(1f, 1f, 0f, false, false, 20f, 19f); verticalLineTo(17f)
            }
        }
    }

    val Download: ImageVector by lazy {
        icon("Download") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 4f); verticalLineTo(15f)
                moveTo(7f, 10f); lineTo(12f, 15f); lineTo(17f, 10f)
                moveTo(4f, 17f); verticalLineTo(19f); arcTo(1f, 1f, 0f, false, false, 5f, 20f)
                horizontalLineTo(19f); arcTo(1f, 1f, 0f, false, false, 20f, 19f); verticalLineTo(17f)
            }
        }
    }

    val AiChip: ImageVector by lazy {
        icon("AiChip") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(7f, 7f); horizontalLineTo(17f); verticalLineTo(17f); horizontalLineTo(7f); close()
                moveTo(10f, 10f); horizontalLineTo(14f); verticalLineTo(14f); horizontalLineTo(10f); close()
                moveTo(9f, 4f); verticalLineTo(7f)
                moveTo(15f, 4f); verticalLineTo(7f)
                moveTo(9f, 17f); verticalLineTo(20f)
                moveTo(15f, 17f); verticalLineTo(20f)
                moveTo(4f, 9f); horizontalLineTo(7f)
                moveTo(4f, 15f); horizontalLineTo(7f)
                moveTo(17f, 9f); horizontalLineTo(20f)
                moveTo(17f, 15f); horizontalLineTo(20f)
            }
        }
    }

    val VolumeOn: ImageVector by lazy {
        icon("VolumeOn") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 9.5f); horizontalLineTo(8f); lineTo(13f, 5.5f); verticalLineTo(18.5f)
                lineTo(8f, 14.5f); horizontalLineTo(4f); close()
                moveTo(16.5f, 9f); curveTo(18f, 10.5f, 18f, 13.5f, 16.5f, 15f)
                moveTo(19f, 6.5f); curveTo(21.5f, 9.5f, 21.5f, 14.5f, 19f, 17.5f)
            }
        }
    }

    val VolumeOff: ImageVector by lazy {
        icon("VolumeOff") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 9.5f); horizontalLineTo(8f); lineTo(13f, 5.5f); verticalLineTo(18.5f)
                lineTo(8f, 14.5f); horizontalLineTo(4f); close()
                moveTo(16.5f, 9.5f); lineTo(21f, 14f)
                moveTo(21f, 9.5f); lineTo(16.5f, 14f)
            }
        }
    }

    val Rewind10: ImageVector by lazy {
        icon("Rewind10") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(11f, 17f); lineTo(5f, 12f); lineTo(11f, 7f)
                moveTo(19f, 17f); lineTo(13f, 12f); lineTo(19f, 7f)
            }
        }
    }

    val Forward10: ImageVector by lazy {
        icon("Forward10") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5f, 7f); lineTo(11f, 12f); lineTo(5f, 17f)
                moveTo(13f, 7f); lineTo(19f, 12f); lineTo(13f, 17f)
            }
        }
    }

    val Close: ImageVector by lazy {
        icon("Close") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(6f, 6f); lineTo(18f, 18f)
                moveTo(18f, 6f); lineTo(6f, 18f)
            }
        }
    }

    val Trash: ImageVector by lazy {
        icon("Trash") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 6f); horizontalLineTo(20f)
                moveTo(9f, 6f); verticalLineTo(4f); horizontalLineTo(15f); verticalLineTo(6f)
                moveTo(6f, 6f); lineTo(7f, 19f); arcTo(1.5f, 1.5f, 0f, false, false, 8.5f, 20.5f)
                horizontalLineTo(15.5f); arcTo(1.5f, 1.5f, 0f, false, false, 17f, 19f); lineTo(18f, 6f)
                moveTo(10f, 10f); verticalLineTo(16.5f)
                moveTo(14f, 10f); verticalLineTo(16.5f)
            }
        }
    }

    val Library: ImageVector by lazy {
        icon("Library") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 6f); horizontalLineTo(14f)
                moveTo(4f, 11f); horizontalLineTo(14f)
                moveTo(4f, 16f); horizontalLineTo(10f)
                moveTo(16f, 16.5f); verticalLineTo(7f); lineTo(20f, 6f)
                moveTo(14.5f, 16.5f)
                arcTo(1.8f, 1.8f, 0f, true, true, 18.1f, 16.5f)
                arcTo(1.8f, 1.8f, 0f, true, true, 14.5f, 16.5f)
            }
        }
    }

    val Drums: ImageVector by lazy {
        icon("Drums") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                // Drum body + drumsticks
                moveTo(4f, 11f); horizontalLineTo(20f)
                moveTo(5f, 11f); verticalLineTo(17f); curveTo(5f, 19f, 19f, 19f, 19f, 17f); verticalLineTo(11f)
                moveTo(6f, 5f); lineTo(12f, 9f)
                moveTo(18f, 5f); lineTo(12f, 9f)
                moveTo(9f, 11f); verticalLineTo(18f)
                moveTo(15f, 11f); verticalLineTo(18f)
            }
        }
    }

    val Bass: ImageVector by lazy {
        icon("Bass") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                // Low-frequency subwoofer wave
                moveTo(5f, 4f); horizontalLineTo(19f); verticalLineTo(20f); horizontalLineTo(5f); close()
                moveTo(12f, 9f)
                arcTo(4.5f, 4.5f, 0f, true, true, 11.99f, 9f)
                moveTo(12f, 12f)
                arcTo(1.5f, 1.5f, 0f, true, true, 11.99f, 12f)
            }
        }
    }

    val Share: ImageVector by lazy {
        icon("Share") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(18f, 5f); arcTo(2.5f, 2.5f, 0f, true, true, 17.99f, 5f)
                moveTo(6f, 12f); arcTo(2.5f, 2.5f, 0f, true, true, 5.99f, 12f)
                moveTo(18f, 19f); arcTo(2.5f, 2.5f, 0f, true, true, 17.99f, 19f)
                moveTo(8.2f, 10.8f); lineTo(15.8f, 6.2f)
                moveTo(8.2f, 13.2f); lineTo(15.8f, 17.8f)
            }
        }
    }

    val RepeatLoop: ImageVector by lazy {
        icon("RepeatLoop") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(17f, 4f); lineTo(20f, 7f); lineTo(17f, 10f)
                moveTo(4f, 11f); verticalLineTo(9f); arcTo(2f, 2f, 0f, false, true, 6f, 7f); horizontalLineTo(20f)
                moveTo(7f, 20f); lineTo(4f, 17f); lineTo(7f, 14f)
                moveTo(20f, 13f); verticalLineTo(15f); arcTo(2f, 2f, 0f, false, true, 18f, 17f); horizontalLineTo(4f)
            }
        }
    }

    val RecordDot: ImageVector by lazy {
        icon("RecordDot") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f
            ) {
                moveTo(12f, 4f)
                arcTo(8f, 8f, 0f, true, true, 11.99f, 4f)
            }
            path(fill = SolidColor(Color.White)) {
                moveTo(12f, 8f)
                arcTo(4f, 4f, 0f, true, true, 11.99f, 8f)
            }
        }
    }

    val StopSquare: ImageVector by lazy {
        icon("StopSquare") {
            path(fill = SolidColor(Color.White)) {
                moveTo(6.5f, 6.5f)
                horizontalLineTo(17.5f)
                verticalLineTo(17.5f)
                horizontalLineTo(6.5f)
                close()
            }
        }
    }

    val Search: ImageVector by lazy {
        icon("Search") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(11f, 4f)
                arcTo(7f, 7f, 0f, true, true, 10.99f, 4f)
                moveTo(16.2f, 16.2f)
                lineTo(20.5f, 20.5f)
            }
        }
    }

    val EditPencil: ImageVector by lazy {
        icon("EditPencil") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(16.5f, 3.5f)
                lineTo(20.5f, 7.5f)
                lineTo(8f, 20f)
                horizontalLineTo(4f)
                verticalLineTo(16f)
                close()
                moveTo(14f, 6f)
                lineTo(18f, 10f)
            }
        }
    }

    val Sliders: ImageVector by lazy {
        icon("Sliders") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(6f, 4f); verticalLineTo(20f)
                moveTo(12f, 4f); verticalLineTo(20f)
                moveTo(18f, 4f); verticalLineTo(20f)
                moveTo(4f, 9f); horizontalLineTo(8f)
                moveTo(10f, 15f); horizontalLineTo(14f)
                moveTo(16f, 10f); horizontalLineTo(20f)
            }
        }
    }

    val Plus: ImageVector by lazy {
        icon("Plus") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2.1f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(12f, 5f); verticalLineTo(19f)
                moveTo(5f, 12f); horizontalLineTo(19f)
            }
        }
    }

    val Lyrics: ImageVector by lazy {
        icon("Lyrics") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 6f); horizontalLineTo(17f)
                moveTo(4f, 11f); horizontalLineTo(20f)
                moveTo(4f, 16f); horizontalLineTo(14f)
                moveTo(4f, 20f); horizontalLineTo(10f)
            }
        }
    }

    val Fullscreen: ImageVector by lazy {
        icon("Fullscreen") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 9f); verticalLineTo(4f); horizontalLineTo(9f)
                moveTo(15f, 4f); horizontalLineTo(20f); verticalLineTo(9f)
                moveTo(20f, 15f); verticalLineTo(20f); horizontalLineTo(15f)
                moveTo(9f, 20f); horizontalLineTo(4f); verticalLineTo(15f)
            }
        }
    }

    val SkipPrevious: ImageVector by lazy {
        icon("SkipPrevious") {
            path(fill = SolidColor(Color.White)) {
                moveTo(6f, 6f); horizontalLineTo(8.2f); verticalLineTo(18f); horizontalLineTo(6f); close()
                moveTo(18f, 6f); lineTo(9.5f, 12f); lineTo(18f, 18f); close()
            }
        }
    }

    val SkipNext: ImageVector by lazy {
        icon("SkipNext") {
            path(fill = SolidColor(Color.White)) {
                moveTo(15.8f, 6f); horizontalLineTo(18f); verticalLineTo(18f); horizontalLineTo(15.8f); close()
                moveTo(6f, 6f); lineTo(14.5f, 12f); lineTo(6f, 18f); close()
            }
        }
    }

    val Shuffle: ImageVector by lazy {
        icon("Shuffle") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(16f, 4f); lineTo(20f, 7f); lineTo(16f, 10f)
                moveTo(4f, 17f); lineTo(9f, 17f); lineTo(15f, 7f); lineTo(20f, 7f)
                moveTo(16f, 14f); lineTo(20f, 17f); lineTo(16f, 20f)
                moveTo(4f, 7f); lineTo(9f, 7f); lineTo(11f, 10.3f)
                moveTo(13.2f, 14f); lineTo(15f, 17f); lineTo(20f, 17f)
            }
        }
    }

    private inline fun icon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector {
        return ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply(block).build()
    }
}
