package app.tinyasr.notes.engine

/** The recognizer could not do its work; the message is for the log, not for people. */
class EngineException(message: String) : Exception(message)

/** Gives 16 kHz mono audio to a recognition. */
interface AudioSource {
    /** The next block, waiting for it if necessary; null at the end. */
    fun next(): ShortArray?
}

/** Hears of the words of a recognition, on the thread that runs it. Words come as [Words.decode] reads them. */
interface WordSink {
    /** Final words, after all earlier ones. */
    fun onCommit(words: String)

    /** All final words, in place of those there were. */
    fun onReplace(words: String) = Unit

    /** Words that may still change, in place of the previous ones. */
    fun onPartial(words: String) = Unit

    /** Seconds of a recording done so far. */
    fun onPosition(seconds: Float) = Unit
}

/**
 * tinyasr and tinytranslate (native/src/lib.rs). A model is given by the path of its file and stays loaded until another one is used or
 * [unload] is called. Everything here blocks, and throws [EngineException] or whatever the source or sink threw.
 */
object Native {
    init {
        System.loadLibrary("tinynotes")
    }

    @JvmStatic external fun load(model: String)

    /** Frees the models once nothing uses it any more. */
    @JvmStatic external fun unload()

    /** Recognizes live audio, telling words while they are spoken. */
    @JvmStatic external fun listen(model: String, language: String, source: AudioSource, sink: WordSink)

    /** Recognizes a finished recording, more accurately than [listen]. */
    @JvmStatic external fun transcribe(model: String, language: String, source: AudioSource, sink: WordSink)

    /**
     * [text] in another language, with the packs [from] and [to] in [folder]. [locale] says how that language is written.
     * One translation at a time; others wait.
     */
    @JvmStatic external fun translate(folder: String, from: String, to: String, locale: String, text: String): String
}
