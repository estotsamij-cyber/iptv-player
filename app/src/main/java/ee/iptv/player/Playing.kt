package ee.iptv.player

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.widget.Toast
import androidx.media3.common.*
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil

/** decoders as chosen in the settings, shared by the TV player and the library player */
fun renderers(context: Context, s: Settings): DefaultRenderersFactory {
    // a sink that knows nothing about the TV takes plain PCM only, so the box's volume works on every channel
    val factory = object : DefaultRenderersFactory(context) {
        @Suppress("DEPRECATION")
        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink? =
            if (s.direct) super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)
            else DefaultAudioSink.Builder().build()
    }
    factory.setEnableDecoderFallback(true)
    factory.setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
    if (s.software) factory.setMediaCodecSelector(MediaCodecSelector { mime, secure, tunneling ->
        MediaCodecUtil.getDecoderInfos(mime, secure, tunneling).sortedByDescending { it.softwareOnly }
    })
    return factory
}

/** dialog with the audio or subtitle tracks of what is playing */
fun Activity.chooseTracks(p: Player, type: Int, header: String) {
    val found = ArrayList<Pair<TrackGroup, Int>>()
    val names = ArrayList<String>()
    for (g in p.currentTracks.groups) {
        if (g.type != type) continue
        for (i in 0 until g.length) {
            if (!g.isTrackSupported(i)) continue
            val f = g.getTrackFormat(i)
            found.add(g.mediaTrackGroup to i)
            names.add(listOfNotNull(f.label, f.language, f.sampleMimeType?.substringAfter('/')).joinToString(" · ").ifEmpty { "Дорожка ${names.size + 1}" })
        }
    }
    if (type == C.TRACK_TYPE_TEXT) names.add(0, "Выключить")
    if (names.isEmpty()) { Toast.makeText(this, "Других дорожек нет", Toast.LENGTH_SHORT).show(); return }
    AlertDialog.Builder(this).setTitle(header).setItems(names.toTypedArray()) { _, choice ->
        val i = if (type == C.TRACK_TYPE_TEXT) choice - 1 else choice
        val params = p.trackSelectionParameters.buildUpon().clearOverridesOfType(type).setTrackTypeDisabled(type, i < 0)
        if (i >= 0) params.addOverride(TrackSelectionOverride(found[i].first, found[i].second))
        p.trackSelectionParameters = params.build()
    }.show()
}
