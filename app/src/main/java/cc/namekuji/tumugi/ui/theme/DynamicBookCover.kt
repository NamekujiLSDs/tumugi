package cc.namekuji.tumugi.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import java.io.File

/**
 * 書籍カバー画像（または動的生成カバー）を描画するコンポーネント。
 *
 * 【設計意図と仕様】
 * 1. 実カバー画像が存在する場合:
 *    - CoilのAsyncImageを用いて指定された角丸でクロップ描画します。
 * 2. カバー画像が存在しない・抽出できなかった場合（フォールバック）:
 *    - 単色ベタ塗りや安っぽいプレースホルダーを避け、作品タイトルのハッシュ値に応じた
 *      上品で深みのあるダークニュアンスグラデーション（6パターン）を自動選定します。
 *    - タイトル先頭の記号（【「『など）を除いた最初の有効文字を抽出し、ソフトライトジンク（#A1A1AA）で左下に配置。
 *    - 背景から浮きすぎないよう、外周に繊細な1dpのアウトラインボーダーを適用して引き締めています。
 */
@Composable
fun DynamicBookCover(
    title: String,
    coverImagePath: String?,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 6.dp,
    fontSize: TextUnit = 14.sp
) {
    if (coverImagePath != null && File(coverImagePath).exists()) {
        // 実画像ファイルが存在する場合は画像を優先表示
        AsyncImage(
            model = File(coverImagePath),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier.clip(RoundedCornerShape(cornerRadius))
        )
    } else {
        // 画像がない場合はタイトルハッシュ値から落ち着いたトーンのグラデーションペアを決定
        val hash = title.hashCode().let { if (it < 0) -it else it }
        val (startColor, endColor) = when (hash % 6) {
            0 -> CoverGrad1Start to CoverGrad1End
            1 -> CoverGrad2Start to CoverGrad2End
            2 -> CoverGrad3Start to CoverGrad3End
            3 -> CoverGrad4Start to CoverGrad4End
            4 -> CoverGrad5Start to CoverGrad5End
            else -> CoverGrad6Start to CoverGrad6End
        }
        
        // 記号類を除外して識別性の高い代表文字（イニシャル）を抽出
        val cleanTitle = title.trim()
        val initialChar = cleanTitle.firstOrNull { char ->
            !char.isWhitespace() && char !in "【「『（([<"
        } ?: cleanTitle.firstOrNull() ?: 'T'

        Box(
            modifier = modifier
                .clip(RoundedCornerShape(cornerRadius))
                .border(
                    BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
                    RoundedCornerShape(cornerRadius)
                )
                .background(
                    Brush.linearGradient(
                        colors = listOf(startColor, endColor),
                        start = Offset.Zero,
                        end = Offset.Infinite
                    )
                )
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
