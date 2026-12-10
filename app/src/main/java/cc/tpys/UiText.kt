package cc.tpys

/**
 * Structured, language-neutral note attached to a processed item.
 *
 * Notes are stored as data rather than finished sentences so that switching the
 * app language re-renders the whole list, including results produced before the
 * switch. Every [NoteKey] has exactly one line in each language table.
 */
enum class NoteKey {
    ReadFailed,
    EmptyFile,
    CopyFailed,
    SmallWebpCopied,
    NotWrittenLarger,
    SkippedByUser,
    DecodeFailed,
    DecodeUnsupported,
    DecodeOom,
    AvifBitDepth,
    EncodeFailed,
    UnsupportedFormat,
    ResizeFailed,
    TooLarge,
    CoreNotLoaded,
    CoreCallFailed,
    ProcessError,
    WriteFailed,
    InPlaceNoSource,
    NoParentDir,
    TargetExists,
    LowSpace,
    VerifyFailed,
    DeleteSourceFailed,
    OutDirMissing,
    ExifWritten,
    ExifTooLarge,
    ExifNoExt,
    NoExif,
    HeifExifWritten,
    HeifNoExif,
    AlbumPrivateData,
    CopiedSkipped,
    SystemEncodeFailed,
    SystemDecodeOom,
    SystemFailed,
    GatedAnimated,
    GatedHdr,
}

/** A note plus its parameters. Parameters are read positionally by the table. */
data class Note(val key: NoteKey, val args: List<Any> = emptyList()) {

    fun text(i: Int): String = args.getOrNull(i)?.toString().orEmpty()

    fun num(i: Int): Int = (args.getOrNull(i) as? Number)?.toInt() ?: 0

    companion object {
        fun of(key: NoteKey, vararg args: Any): Note = Note(key, args.toList())
    }
}

/**
 * Exception carrying a [Note] instead of a message.
 *
 * Processing code fails for reasons the UI must translate, so the reason travels
 * as data. [Throwable.toString] still works for logs because the note key is a
 * stable English identifier.
 */
class NoteException(val note: Note, cause: Throwable? = null) :
    java.io.IOException(note.key.name, cause)

/** Maps a caught throwable to a note, keeping the specific reason when present. */
fun Throwable.toNote(fallback: NoteKey): Note =
    (this as? NoteException)?.note ?: Note.of(fallback, message.orEmpty())
