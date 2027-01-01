package ee.iptv.player

import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import java.util.concurrent.atomic.AtomicLong

/** what the network and the decoder are doing while a film plays */
class StreamStats : AnalyticsListener, TransferListener {
    /** how many bytes the player may keep ahead */
    var limit = 0

    private val received = AtomicLong()
    private val recent = ArrayDeque<Pair<Long, Long>>()
    @Volatile private var fileSize = 0L
    private var segmentBits = 0L
    private var segmentMs = 0L
    private var stalls = 0
    private var dropped = 0
    private var ready = false
    private var decoder = ""

    /** another film or episode */
    fun reset() {
        stalls = 0
        dropped = 0
        newStream()
    }

    /** another link of the same film */
    fun newStream() {
        ready = false
        fileSize = 0
        segmentBits = 0
        segmentMs = 0
    }

    /** once a second; the speed is the average of the last five */
    fun sample() {
        recent.addLast(System.nanoTime() to received.get())
        while (recent.size > 6) recent.removeFirst()
    }

    private fun speed(): Float {
        if (recent.size < 2) return 0f
        val (from, first) = recent.first()
        val (to, last) = recent.last()
        return (last - first) * 8000f / (to - from)
    }

    fun describe(p: ExoPlayer): String {
        val format = p.videoFormat
        val need = when {
            segmentMs > 0 -> segmentBits / 1000f / segmentMs
            format != null && format.bitrate > 0 -> format.bitrate / 1_000_000f
            fileSize > 0 && p.duration > 0 -> fileSize * 8 / 1000f / p.duration
            else -> 0f
        }
        val network = "Качает %.1f Мбит/с".format(speed()) +
            (if (need > 0) " · фильму нужно %.1f".format(need) else "") +
            " · запас %d с (до %d МБ)".format(p.totalBufferedDuration / 1000, limit shr 20) +
            " · затыков: $stalls"
        val picture = listOfNotNull(
            format?.let { it.codecs ?: it.sampleMimeType?.substringAfter('/') },
            format?.frameRate?.takeIf { it > 0 }?.let { "%.0f к/с".format(it) },
            decoder.takeIf { it.isNotEmpty() },
            "пропущено кадров: $dropped"
        ).joinToString(" · ")
        return network + "\n" + picture
    }

    override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
        if (state == Player.STATE_READY) ready = true
        else if (state == Player.STATE_BUFFERING && ready) { stalls++; ready = false }
    }

    // waiting after a jump to another place is not a stall
    override fun onPositionDiscontinuity(eventTime: AnalyticsListener.EventTime, oldPosition: Player.PositionInfo,
                                         newPosition: Player.PositionInfo, reason: Int) {
        if (reason == Player.DISCONTINUITY_REASON_SEEK) ready = false
    }

    override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
        dropped += droppedFrames
    }

    override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String,
                                           initializedTimestampMs: Long, initializationDurationMs: Long) {
        decoder = decoderName
    }

    // the real weight of the picture, from the pieces of an HLS stream
    override fun onLoadCompleted(eventTime: AnalyticsListener.EventTime, loadEventInfo: LoadEventInfo, mediaLoadData: MediaLoadData) {
        if (mediaLoadData.dataType != C.DATA_TYPE_MEDIA || mediaLoadData.trackType == C.TRACK_TYPE_AUDIO ||
            mediaLoadData.trackType == C.TRACK_TYPE_TEXT) return
        val length = mediaLoadData.mediaEndTimeMs - mediaLoadData.mediaStartTimeMs
        if (mediaLoadData.mediaStartTimeMs == C.TIME_UNSET || length <= 0 || length > 60_000) return
        segmentBits += loadEventInfo.bytesLoaded * 8
        segmentMs += length
    }

    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {}

    // a film in one file: its size tells how heavy it is
    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        val headers = (source as? HttpDataSource)?.responseHeaders ?: return
        val length = headers.entries.firstOrNull { it.key.equals("Content-Length", true) }
            ?.value?.firstOrNull()?.toLongOrNull() ?: return
        val whole = dataSpec.position + length
        if (whole > 200L shl 20) fileSize = whole
    }

    override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
        if (isNetwork) received.addAndGet(bytesTransferred.toLong())
    }

    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {}
}
