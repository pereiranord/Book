package com.pereiranord.book.core.recorder

/** Cabeçalho ADTS para quadros AAC-LC: permite gravar um fluxo .aac sem precisar voltar no arquivo. */
object Adts {
    private val RATES = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)

    fun frequencyIndex(sampleRate: Int): Int {
        val i = RATES.indexOf(sampleRate)
        require(i >= 0) { "Taxa de amostragem sem suporte em ADTS: $sampleRate" }
        return i
    }

    /** [frameLength] = tamanho do quadro AAC sem cabeçalho. */
    fun header(frameLength: Int, sampleRate: Int, channels: Int, profile: Int = 2): ByteArray {
        val freq = frequencyIndex(sampleRate)
        val len = frameLength + 7
        require(len < (1 shl 13)) { "Quadro grande demais" }
        return byteArrayOf(
            0xFF.toByte(),
            0xF1.toByte(), // MPEG-4, sem CRC
            (((profile - 1) shl 6) or (freq shl 2) or (channels shr 2)).toByte(),
            (((channels and 3) shl 6) or (len shr 11)).toByte(),
            ((len and 0x7FF) shr 3).toByte(),
            (((len and 7) shl 5) or 0x1F).toByte(),
            0xFC.toByte(),
        )
    }
}

enum class RecQuality(val label: String, val sampleRate: Int, val channels: Int, val bitRate: Int) {
    NORMAL("Normal (voz, menor arquivo)", 44100, 1, 96_000),
    HIGH("Alta (música/ambiente)", 48000, 2, 192_000),
}
