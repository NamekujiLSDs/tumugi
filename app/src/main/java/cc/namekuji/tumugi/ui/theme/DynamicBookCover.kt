package cc.namekuji.tumugi.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import java.io.File

private val COVER_GRADIENTS = listOf(
    CoverGrad1Start to CoverGrad1End,
    CoverGrad2Start to CoverGrad2End,
    CoverGrad3Start to CoverGrad3End,
    CoverGrad4Start to CoverGrad4End,
    CoverGrad5Start to CoverGrad5End,
    CoverGrad6Start to CoverGrad6End
)

/**
 * 書籍カバー画像（または動的生成カバー）を描画するコンポーネント。
 *
 * 【設計意図と仕様】
 * - 実画像パスが指定された場合は Coil で非同期ロードし、メインスレッドでの File.exists() I/O を回避します。
 * - 画像未指定または読み込み失敗時は、タイトルハッシュ値に応じたダークニュアンスグラデーションと
 *   代表文字（#A1A1AA）＋ 1dp アウトラインボーダーでフォールバック描画します。
 */
@Composable
fun DynamicBookCover(
    title: String,
    coverImagePath: String?,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 6.dp,
    fontSize: TextUnit = 14.sp
) {
    val shape = remember(cornerRadius) { RoundedCornerShape(cornerRadius) }
    var imageFailed by remember(coverImagePath) { mutableStateOf(false) }

    if (!coverImagePath.isNullOrBlank() && !imageFailed) {
        val context = LocalContext.current
        val request = remember(coverImagePath, context) {
            ImageRequest.Builder(context)
                .data(File(coverImagePath))
                .crossfade(true)
                .build()
        }
        AsyncImage(
            model = request,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            onError = { imageFailed = true },
            modifier = modifier.clip(shape)
        )
    } else {
        val gradientBrush = remember(title) {
            val idx = Math.floorMod(title.hashCode(), COVER_GRADIENTS.size)
            val (startColor, endColor) = COVER_GRADIENTS[idx]
            Brush.linearGradient(
                colors = listOf(startColor, endColor),
                start = Offset.Zero,
                end = Offset.Infinite
            )
        }

        val initialChar = remember(title) {
            val cleanTitle = title.trim()
            cleanTitle.firstOrNull { char ->
                !char.isWhitespace() && char !in "【「『（([<"
            } ?: cleanTitle.firstOrNull() ?: 'T'
        }

        Box(
            modifier = modifier
                .clip(shape)
                .border(
                    BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
                    shape
                )
                .background(gradientBrush)
                .padding(horizontal = 6.dp, vertical = 5.dp),
            contentAlignment = Alignment.BottomStart
        ) {
            Text(
                text = initialChar.toString(),
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.SemiBold,
                fontSize = fontSize,
                color = Color(0xFFA1A1AA)
            )
        }
    }
}
