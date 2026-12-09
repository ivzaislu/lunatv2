package app.lunatv.player.playback

import android.content.Context
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import app.lunatv.core.AudioDecoder
import app.lunatv.core.AudioOutput
import app.lunatv.core.PlaybackPreferences
import app.lunatv.core.VideoDecoder
import app.lunatv.core.StereoDownmix

/** Only audio uses the bundled FFmpeg extension. Video stays on MediaCodec.
 * AUTO uses the system renderer first, FFmpeg for formats it cannot handle.
 * SOFTWARE prefers FFmpeg; the system renderer remains for raw PCM or
 * formats not supported by this audio-only build. No video transcoding. */
@OptIn(UnstableApi::class)
internal class AudioRenderers(context: Context, private val prefs: PlaybackPreferences,
                              private val reportOutput: (ConfiguredAudioOutput?) -> Unit = {}) : DefaultRenderersFactory(context) {
    init {
        setEnableDecoderFallback(prefs.decoderFallback)
        setMediaCodecSelector(MediaCodecSelector { mime, secure, tunnel ->
            val decoders = MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunnel)
            if (!MimeTypes.isVideo(mime)) decoders
            else when (prefs.videoDecoder) {
                VideoDecoder.AUTO -> decoders
                VideoDecoder.HARDWARE -> decoders.filter { it.hardwareAccelerated }
                VideoDecoder.SOFTWARE -> decoders.filter { it.softwareOnly }
            }
        })
    }

    override fun buildAudioRenderers(context: Context, extensionRendererMode: Int,
                                     mediaCodecSelector: MediaCodecSelector, enableDecoderFallback: Boolean,
                                     audioSink: AudioSink, eventHandler: Handler,
                                     eventListener: AudioRendererEventListener, out: ArrayList<Renderer>) {
        val audioIndex = out.size
        // Explicit direct reference prevents reflection/R8 issues. Do not
        // enable the upstream experimental FFmpeg video renderer.
        super.buildAudioRenderers(context, EXTENSION_RENDERER_MODE_OFF, mediaCodecSelector,
            enableDecoderFallback, audioSink, eventHandler, eventListener, out)
        if (prefs.audioDecoder != AudioDecoder.SYSTEM && FfmpegLibrary.isAvailable()) {
            val renderer = FfmpegAudioRenderer(eventHandler, eventListener, audioSink)
            if (prefs.audioDecoder == AudioDecoder.SOFTWARE) out.add(audioIndex, renderer)
            else out.add(renderer)
        }
    }

    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean,
                                enableAudioTrackPlaybackParams: Boolean): AudioSink? {
        val stereo = prefs.audioOutput == AudioOutput.STEREO
        val builder = DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(enableFloatOutput && !stereo)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
        if (stereo) {
            val mixer = ChannelMixingAudioProcessor()
            for (channels in 1..8) mixer.putChannelMixingMatrix(
                ChannelMixingMatrix(channels, 2, StereoDownmix.coefficients(channels)))
            builder.setAudioProcessors(arrayOf(mixer))
        }
        val sink = builder.build()
        val encodedAllowed = prefs.audioOutput == AudioOutput.AUTO && prefs.audioDecoder != AudioDecoder.SOFTWARE
        return object : ForwardingAudioSink(sink) {
            override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
                super.configure(inputFormat, specifiedBufferSize, outputChannels)
                val raw = inputFormat.sampleMimeType == MimeTypes.AUDIO_RAW
                reportOutput(ConfiguredAudioOutput(
                    if (!raw) null else if (stereo) 2 else (outputChannels?.size ?: inputFormat.channelCount).takeIf { it > 0 },
                    !raw))
            }
            override fun reset() {
                super.reset()
                reportOutput(null)
            }
            override fun getFormatSupport(format: Format): Int {
                if (!encodedAllowed && format.sampleMimeType != MimeTypes.AUDIO_RAW) return AudioSink.SINK_FORMAT_UNSUPPORTED
                if (stereo && format.channelCount > 8) return AudioSink.SINK_FORMAT_UNSUPPORTED
                return super.getFormatSupport(format)
            }
            override fun supportsFormat(format: Format): Boolean = getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED
            override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport =
                if (encodedAllowed) super.getFormatOffloadSupport(format) else AudioOffloadSupport.DEFAULT_UNSUPPORTED
        }
    }
}

/** Configured sink format, not a claim about physical HDMI/speaker channels. */
internal data class ConfiguredAudioOutput(val pcmChannels: Int?, val encoded: Boolean)

@OptIn(UnstableApi::class)
internal object FfmpegAudioSupport {
    fun version(): String? = runCatching { FfmpegLibrary.getVersion() }.getOrNull()
    fun available(): Boolean = version() != null
}
