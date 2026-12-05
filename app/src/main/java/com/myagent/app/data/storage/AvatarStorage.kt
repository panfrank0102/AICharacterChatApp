package com.myagent.app.data.storage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 角色卡头像本地存储与内存缩略图缓存。
 *
 * 导入 PNG 角色卡时将图片压缩保存到应用私有目录 `filesDir/avatars/`，
 * 删除会话时同步清理对应文件；展示层通过 [loadBitmap] 读取并复用 [LruCache]，避免滚动时重复解码。
 */
object AvatarStorage {

    private const val DIR_NAME = "avatars"
    private const val MAX_AVATAR_PX = 512
    private const val JPEG_QUALITY = 88
    private const val CACHE_SIZE = 32

    private val PNG_SIGNATURE = byteArrayOf(
        0x89.toByte(),
        0x50,
        0x4E,
        0x47,
        0x0D,
        0x0A,
        0x1A,
        0x0A,
    )

    private lateinit var avatarDir: File
    private val memoryCache = LruCache<String, Bitmap>(CACHE_SIZE)

    /** 使用 Application Context 完成初始化（幂等）。 */
    fun init(context: Context) {
        avatarDir = File(context.applicationContext.filesDir, DIR_NAME)
    }

    /** 判断原始字节是否为 PNG 图片文件（用于角色卡导入时识别图片卡与纯 JSON 卡）。 */
    fun isPngBytes(bytes: ByteArray): Boolean {
        if (bytes.size < PNG_SIGNATURE.size) return false
        for (i in PNG_SIGNATURE.indices) {
            if (bytes[i] != PNG_SIGNATURE[i]) return false
        }
        return true
    }

    /**
     * 解码并缩放原始图片字节，保存为本地 JPEG 文件，返回其绝对路径；
     * 若未初始化或字节不是有效图片则返回空串。
     */
    fun saveFromBytes(bytes: ByteArray): String {
        if (!::avatarDir.isInitialized || bytes.isEmpty()) return ""
        val decoded = decodeScaledBitmap(bytes, MAX_AVATAR_PX) ?: return ""
        return runCatching {
            if (!avatarDir.exists()) avatarDir.mkdirs()
            val file = File(avatarDir, "avatar_${UUID.randomUUID()}.jpg")
            FileOutputStream(file).use { out ->
                decoded.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
            }
            memoryCache.put(file.absolutePath, decoded)
            file.absolutePath
        }.getOrDefault("")
    }

    /** 从本地路径加载头像位图（优先命中内存缓存）；路径为空或文件不存在时返回 null。 */
    fun loadBitmap(path: String): Bitmap? {
        if (path.isBlank()) return null
        memoryCache.get(path)?.let { return it }
        val file = File(path)
        if (!file.exists()) return null
        val bitmap = runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull() ?: return null
        memoryCache.put(path, bitmap)
        return bitmap
    }

    /** 从原始字节解码缩略图供导入预览页展示，不写入磁盘。 */
    fun decodePreview(bytes: ByteArray): Bitmap? = decodeScaledBitmap(bytes, MAX_AVATAR_PX)

    /** 安全删除本地头像文件并清理缓存（仅允许删除本应用 avatars 目录内的文件）。 */
    fun delete(path: String) {
        if (path.isBlank()) return
        memoryCache.remove(path)
        if (!::avatarDir.isInitialized) return
        runCatching {
            val file = File(path)
            if (file.parentFile?.canonicalPath == avatarDir.canonicalPath && file.exists()) {
                file.delete()
            }
        }
    }

    private fun decodeScaledBitmap(bytes: ByteArray, maxSizePx: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val rawWidth = bounds.outWidth
        val rawHeight = bounds.outHeight
        if (rawWidth <= 0 || rawHeight <= 0) return null

        var sampleSize = 1
        while (rawWidth / (sampleSize * 2) >= maxSizePx && rawHeight / (sampleSize * 2) >= maxSizePx) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val sampled = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null

        val largest = max(sampled.width, sampled.height)
        if (largest <= maxSizePx) return sampled

        val scale = maxSizePx.toFloat() / largest.toFloat()
        val targetW = (sampled.width * scale).roundToInt().coerceAtLeast(1)
        val targetH = (sampled.height * scale).roundToInt().coerceAtLeast(1)
        val resized = Bitmap.createScaledBitmap(sampled, targetW, targetH, true)
        if (resized !== sampled) {
            sampled.recycle()
        }
        return resized
    }
}
