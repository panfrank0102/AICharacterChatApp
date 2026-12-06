package com.myagent.app.domain.import

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.CRC32

/**
 * PNG 角色卡写回工具（纯 Kotlin，可单元测试）。
 *
 * 保留原 PNG 的全部图像数据块（`IHDR`、`IDAT`、`PLTE`、`tRNS`、`IEND` 等），
 * 剔除旧的 `ccv3` / `chara` 文本块（`tEXt` / `iTXt` / `zTXt`），
 * 并在 `IEND` 之前写入新的标准 Base64 `tEXt` 块（同时写入 `ccv3` 与 `chara` 以兼容酒馆与本应用），
 * 重新计算标准 IEEE CRC32，输出合法的新 PNG 字节流。
 */
object PngCardWriter {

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

    private val CARD_TEXT_KEYWORDS = setOf("ccv3", "chara")

    /**
     * 把新的角色卡 JSON 写入原 PNG 图片字节，生成新的 PNG 角色卡字节数组。
     *
     * @param originalPng 原始 PNG 文件字节
     * @param cardJson 新的 V3 角色卡 JSON 文本（UTF-8）
     * @return 写入新元数据后的 PNG 字节数组
     * @throws IllegalArgumentException 输入不是合法 PNG
     */
    fun embedCardJson(originalPng: ByteArray, cardJson: String): ByteArray {
        require(isPng(originalPng)) { "输入不是有效的 PNG 图片" }

        val encodedBase64 = Base64.getEncoder().encodeToString(cardJson.toByteArray(Charsets.UTF_8))
        val out = ByteArrayOutputStream(originalPng.size + encodedBase64.length * 2 + 128)
        out.write(PNG_SIGNATURE)

        var position = PNG_SIGNATURE.size
        var inserted = false

        while (originalPng.size - position >= 12) {
            val length = readBigEndianInt(originalPng, position)
            val type = String(originalPng, position + 4, 4, Charsets.ISO_8859_1)
            val dataStart = position + 8
            val dataEndLong = dataStart.toLong() + length.toLong()
            require(length >= 0 && dataEndLong + 4L <= originalPng.size.toLong()) {
                "PNG 数据块损坏或不完整"
            }
            val dataEnd = dataEndLong.toInt()
            val chunkEnd = dataEnd + 4

            // 剔除旧的角色卡文本块，避免残留庞大的旧扩展脚本与旧元数据。
            if (isCardTextChunk(type, originalPng, dataStart, dataEnd)) {
                position = chunkEnd
                continue
            }

            if (type == "IEND" && !inserted) {
                writeTextChunk(out, "ccv3", encodedBase64)
                writeTextChunk(out, "chara", encodedBase64)
                inserted = true
            }

            out.write(originalPng, position, chunkEnd - position)
            position = chunkEnd
        }

        if (!inserted) {
            writeTextChunk(out, "ccv3", encodedBase64)
            writeTextChunk(out, "chara", encodedBase64)
            writeChunk(out, "IEND", ByteArray(0))
        }

        return out.toByteArray()
    }

    private fun isPng(bytes: ByteArray): Boolean =
        bytes.size >= PNG_SIGNATURE.size &&
            PNG_SIGNATURE.indices.all { index -> bytes[index] == PNG_SIGNATURE[index] }

    private fun isCardTextChunk(type: String, bytes: ByteArray, start: Int, end: Int): Boolean {
        if (type != "tEXt" && type != "iTXt" && type != "zTXt") return false
        var zero = -1
        for (i in start until end) {
            if (bytes[i].toInt() == 0) {
                zero = i
                break
            }
        }
        if (zero <= start) return false
        val keyword = String(bytes, start, zero - start, Charsets.ISO_8859_1)
        return keyword in CARD_TEXT_KEYWORDS
    }

    private fun writeTextChunk(out: ByteArrayOutputStream, keyword: String, asciiValue: String) {
        val kwBytes = keyword.toByteArray(Charsets.ISO_8859_1)
        val valBytes = asciiValue.toByteArray(Charsets.ISO_8859_1)
        val data = ByteArray(kwBytes.size + 1 + valBytes.size)
        System.arraycopy(kwBytes, 0, data, 0, kwBytes.size)
        data[kwBytes.size] = 0
        System.arraycopy(valBytes, 0, data, kwBytes.size + 1, valBytes.size)
        writeChunk(out, "tEXt", data)
    }

    private fun writeChunk(out: ByteArrayOutputStream, type: String, data: ByteArray) {
        val typeBytes = type.toByteArray(Charsets.ISO_8859_1)
        require(typeBytes.size == 4)
        writeBigEndianInt(out, data.size)
        out.write(typeBytes)
        out.write(data)
        val crc = CRC32().apply {
            update(typeBytes)
            update(data)
        }.value.toInt()
        writeBigEndianInt(out, crc)
    }

    private fun readBigEndianInt(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 24) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
            (bytes[offset + 3].toInt() and 0xFF)

    private fun writeBigEndianInt(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 24) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }
}
