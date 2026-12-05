package com.myagent.app.ui.common

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.myagent.app.data.storage.AvatarStorage
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 无头像图片时的柔和酒馆色盘（双色渐变），按角色名稳定映射。 */
private val FallbackGradients: List<Pair<Color, Color>> = listOf(
    Color(0xFF7B5B3E) to Color(0xFF563D27), // 橡木暖棕
    Color(0xFF47627E) to Color(0xFF2E435A), // 青黛深蓝
    Color(0xFF56735B) to Color(0xFF39523E), // 松针墨绿
    Color(0xFF83555A) to Color(0xFF5C383C), // 暗红酒棕
    Color(0xFF6B5D80) to Color(0xFF493E5B), // 暮霭灰紫
    Color(0xFF8C6E42) to Color(0xFF634B29), // 古铜琥珀
)

/**
 * 通用角色头像组件：
 * - 优先展示本地落盘头像（[avatarPath]）或导入预览原始字节（[avatarBytes]）；
 * - 无图片时自动降级为带柔和渐变的标题首字头像，保证视觉完整统一。
 */
@Composable
fun CharacterAvatar(
    name: String,
    modifier: Modifier = Modifier,
    avatarPath: String = "",
    avatarBytes: ByteArray? = null,
    size: Dp = 44.dp,
    shape: Shape = CircleShape,
) {
    val bitmap by produceState<Bitmap?>(
        initialValue = null,
        key1 = avatarPath,
        key2 = avatarBytes,
    ) {
        value = withContext(Dispatchers.IO) {
            when {
                avatarPath.isNotBlank() -> AvatarStorage.loadBitmap(avatarPath)
                avatarBytes != null -> AvatarStorage.decodePreview(avatarBytes)
                else -> null
            }
        }
    }

    val imageBitmap = remember(bitmap) { bitmap?.asImageBitmap() }
    val initialChar = remember(name) {
        name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "聊"
    }
    val gradient = remember(name) {
        val index = abs(name.trim().hashCode()) % FallbackGradients.size
        FallbackGradients[index]
    }

    Surface(
        modifier = modifier.size(size),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f)),
    ) {
        if (imageBitmap != null) {
            Image(
                bitmap = imageBitmap,
                contentDescription = "$name 头像",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.linearGradient(listOf(gradient.first, gradient.second)),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = initialChar,
                    color = Color(0xFFF6F1E9),
                    fontSize = (size.value * 0.42f).sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
