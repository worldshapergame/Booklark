package com.brainiac.booklark.vision

import com.brainiac.booklark.voices.ModelFile
import com.brainiac.booklark.voices.ModelPack

/**
 * The text recognition models, downloaded when first needed: PaddlePaddle's own ONNX exports on Hugging Face
 * (Apache-2.0), each pinned to a revision and checked file by file.
 */
object OcrPacks {
    const val DETECTOR = "detector.onnx"
    const val RECOGNIZER = "recognizer.onnx"
    const val RECOGNIZER_CONFIG = "recognizer.yml"
    const val PAGE_ORIENTATION = "page-orientation.onnx"
    const val FLATTENER = "flattener.onnx"
    /** The model card, which states the licence. */
    const val CARD = "README.md"

    private const val HF = "https://huggingface.co/PaddlePaddle/"

    private fun file(path: String, repo: String, revision: String, name: String, size: Long, sha256: String) =
        ModelFile(path, size, sha256, from = "$HF$repo/resolve/$revision/$name")

    private const val DET = "PP-OCRv6_small_det_onnx"
    private const val DET_REV = "28fe5895c24fd108c19eb3e8479f4ab385fbfc62"
    private const val REC = "PP-OCRv6_small_rec_onnx"
    private const val REC_REV = "b8f84f0b80c529de40b4fbb3544b84fa7233a513"
    private const val PAGE = "PP-LCNet_x1_0_doc_ori_onnx"
    private const val PAGE_REV = "7330ab7039123e46af2dc03154b9969aa412c61d"
    private const val UVDOC = "UVDoc_onnx"
    private const val UVDOC_REV = "3bcf535371727d11e783101f79a504c68848aae3"

    /**
     * Finding lines and reading them (PP-OCRv6 small: Latin-script languages, Chinese and Japanese), and telling which
     * way up a page is: about 38 MB.
     */
    val TEXT = ModelPack(
        id = "ocr-text",
        name = "Text recognition (PP-OCRv6)",
        base = HF,
        licence = "Apache-2.0",
        licenceFile = CARD,
        files = listOf(
            file(CARD, REC, REC_REV, "README.md", 16585, "7d46dbd183ac09bd5a2e6b4577dcb29240751b1c00eb6813eca308d529f86806"),
            file(DETECTOR, DET, DET_REV, "inference.onnx", 9880512, "d73e0058b7a8086bbd57f3d10b8bcd4ff95363f67e06e2762b5e814fe9c9410e"),
            file(RECOGNIZER, REC, REC_REV, "inference.onnx", 21159378, "5435fd747c9e0efe15a96d0b378d5bd157e9492ed8fd80edf08f30d02fa24634"),
            file(RECOGNIZER_CONFIG, REC, REC_REV, "inference.yml", 150579, "ab078671bb49f06228eadccd34f1bb501e157f7a047095ffb943ba81512c77d1"),
            file(PAGE_ORIENTATION, PAGE, PAGE_REV, "inference.onnx", 6788069, "af9a0a4f317ff0709ce752067807f819cb15d883f8ecad89f28df1c6ee2d9c92"),
        ),
    )

    /** UVDoc, which flattens a photo of a curved or crumpled page: about 32 MB. */
    val FLATTEN = ModelPack(
        id = "ocr-flatten",
        name = "Page flattening (UVDoc)",
        base = HF,
        licence = "Apache-2.0",
        licenceFile = CARD,
        files = listOf(
            file(CARD, UVDOC, UVDOC_REV, "README.md", 1066, "c348241424903bb3dbc978a394654cda1b444de2318de9f93919a665f627b382"),
            file(FLATTENER, UVDOC, UVDOC_REV, "inference.onnx", 31684150, "54cab30dc2cf347b4f3d6971c833b1c3d84f5ef17280f1f6d15796bff20e63d6"),
        ),
    )

    /** A recogniser for a script PP-OCRv6 doesn't read, and the languages (ISO 639) written in it. */
    class Script(val pack: ModelPack, val languages: Set<String>)

    private fun script(id: String, name: String, revision: String, card: String, yml: Pair<Long, String>, onnx: Pair<Long, String>, languages: Set<String>): Script {
        val repo = "${id}_PP-OCRv5_mobile_rec_onnx"
        return Script(
            ModelPack(
                id = "ocr-$id",
                name = "$name text (PP-OCRv5)",
                base = HF,
                licence = "Apache-2.0",
                licenceFile = CARD,
                files = listOf(
                    file(CARD, repo, revision, "README.md", 28, card),
                    file(RECOGNIZER, repo, revision, "inference.onnx", onnx.first, onnx.second),
                    file(RECOGNIZER_CONFIG, repo, revision, "inference.yml", yml.first, yml.second),
                ),
            ),
            languages,
        )
    }

    // every one of these cards is the same three lines: the licence
    private const val SHORT_CARD = "98b45ea81164d1e1a1dd82255207053b15cd6c69d922a1c5cf3387ce604d4b74"

    /** The other scripts, with the languages PaddleOCR reads with each. */
    val SCRIPTS: List<Script> = listOf(
        script(
            "korean", "Korean", "5c6f574b8e2230adf4287b33e736d71b9fabd28e", SHORT_CARD,
            96039L to "f757fa1c40e99edcf27e9cce879b93eb2a51fa46f5ef39095689b8c37dd75998",
            13418787L to "92f0b7785e64fc9090106a241cf4c1eb97472824558272751b88a2a4476d3a08",
            setOf("ko"),
        ),
        script(
            "eslav", "Russian, Ukrainian and Belarusian", "9a32171fc5718746875e1a261818884517975013", SHORT_CARD,
            4538L to "025039bac23eb4a308efcefa4d58eab3af440767815c6ba6938468bf6353ee5a",
            7887627L to "b3018ef2b09a0250b6e0c8e871c927098363e5fd4df890cc68e8358eb0aaf1bd",
            setOf("ru", "uk", "be"),
        ),
        script(
            "cyrillic", "Cyrillic", "2cef88145434beb8afa9dd82d77d799eb1ad7b29", SHORT_CARD,
            6991L to "5c76cc91fa98410178a09f498db10050d0ec1634a660053d3005ab7be581f501",
            8048799L to "5371ee1ddaa7983cc62d0818d99e982b6804638c85e4f960d59a574094e172e5",
            setOf("bg", "sr", "mk", "mn", "kk", "ky", "tg", "tt", "cv", "ba", "os", "kv", "ab", "ce", "av", "sah", "tyv", "udm"),
        ),
        script(
            "el", "Greek", "8152b89d2ee0e1d4c92decab75fe75e5e3d836b6", SHORT_CARD,
            3317L to "17d85b2fe2d2f24cd4ab07bcbc33e0c126859b956ced36e281dc65e2d0c1f0bf",
            7808735L to "2acf17fcaea2bc81b878e311e6263b8885f48bb03796f75f9f30ed3242bbaa6d",
            setOf("el"),
        ),
        script(
            "arabic", "Arabic", "14aaedcd75825982689ecf5cd64ab33ee083215a", SHORT_CARD,
            6165L to "21368419e6c016c31db55d316d59e11c128e1913e6e6fe10287084710043d3a6",
            7998947L to "799113ebf267fbe742deb99eb36e8d42c9ddc5291ceacf92add41b4d52a59110",
            setOf("ar", "fa", "ug", "ur", "ps", "ku", "sd", "bal"),
        ),
        script(
            "devanagari", "Devanagari", "251aec19e36739540d35e2cc943f6aa7503b98e5", SHORT_CARD,
            5027L to "9bd172dd26440c8ce94d1cde5d5baea6aefdc7cf3c5c8492e0beedef656d4e54",
            7912311L to "cb789212ce96c69d3e74728ae4309d179281d68cb3945d0616b67cafab41c986",
            setOf("hi", "mr", "ne", "bh", "mai", "bho", "new", "gom", "sa", "bgc"),
        ),
        script(
            "th", "Thai", "1d4adbbafb1034a2fd6618498575b81ea7b69f69", SHORT_CARD,
            4667L to "f6ba7fefc38ca1ff398ddafa75d67d16e0b3757c4e6c833adffee98a981766c9",
            7891015L to "27618be66018f8598ac0a526a593f9f1cebf794e7eded93428e8fb016e537f5f",
            setOf("th"),
        ),
        script(
            "ta", "Tamil", "0db89798af0d5218fad9ea7ace0557526e9077f1", SHORT_CARD,
            4579L to "88a28f5a1bb30cabe38a0985cb5e6619fa4f0c7c78e57a08274674228c5219a6",
            7885691L to "c6d2b682d2a0ea4cb1fccdba295976f93fd439964d16cdc666cadef531accbee",
            setOf("ta"),
        ),
        script(
            "te", "Telugu", "f1197c83430241c58c64b0952b3a80366d04eeba", SHORT_CARD,
            4795L to "acebbe53f1831bf28ddfed75aedf58225d7aa5d09100c1d5a9140a2a53b137ce",
            7898759L to "8238bfc46d4cffe720ed6706e3842802467343497428693ff2bfb4e6b3caa36b",
            setOf("te"),
        ),
    )

    /**
     * The recogniser to read [language] (an ISO 639 code, a region after it ignored) with besides [TEXT], or null
     * when [TEXT] reads it itself.
     */
    /**
     * The languages [TEXT] reads by itself (ISO 639): those written in the Latin alphabet (Vietnamese not among them:
     * no recogniser here has its tone marks), Chinese and Japanese.
     */
    val MAIN_LANGUAGES: Set<String> = setOf(
        "en", "fr", "de", "it", "es", "pt", "nl", "pl", "cs", "sk", "sl", "hr", "bs", "ro", "hu", "sv", "da", "no", "fi",
        "et", "lv", "lt", "tr", "id", "ms", "ca", "eu", "gl", "ga", "cy", "sq", "af", "sw", "la", "is", "mt", "az", "uz",
        "tl", "eo", "lb", "fo", "zh", "ja",
    )

    /** Every language whose text can be recognised with these packs. */
    val LANGUAGES: Set<String> get() = MAIN_LANGUAGES + SCRIPTS.flatMap { it.languages }

    fun scriptFor(language: String?): ModelPack? {
        val code = language?.substringBefore('-')?.substringBefore('_')?.lowercase() ?: return null
        return SCRIPTS.firstOrNull { code in it.languages }?.pack
    }

    val ALL: List<ModelPack> get() = listOf(TEXT, FLATTEN) + SCRIPTS.map { it.pack }
}
