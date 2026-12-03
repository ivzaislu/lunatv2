package app.lunatv.player.playback;

import android.content.Context;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.audio.AudioOffloadSupport;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.ForwardingAudioSink;

/** Media3 1.5.1 renderer extension: keep normal routing, but restrict encoded output in PCM mode. */
@UnstableApi
public final class IptvRenderersFactory extends DefaultRenderersFactory {
    private final AudioOutputMode output;
    public IptvRenderersFactory(Context context,AudioOutputMode output){
        super(context);this.output=output;
    }
    @Override protected AudioSink buildAudioSink(Context context,boolean floatOutput,boolean playbackParams){
        AudioSink sink=super.buildAudioSink(context,floatOutput,playbackParams);
        if(sink==null||output==AudioOutputMode.AUTO)return sink;
        return new ForwardingAudioSink(sink){
            @Override public boolean supportsFormat(Format format){
                return getFormatSupport(format)!=AudioSink.SINK_FORMAT_UNSUPPORTED;
            }
            @Override public int getFormatSupport(Format format){
                return MimeTypes.AUDIO_RAW.equals(format.sampleMimeType)?
                    super.getFormatSupport(format):AudioSink.SINK_FORMAT_UNSUPPORTED;
            }
            @Override public AudioOffloadSupport getFormatOffloadSupport(Format format){
                return AudioOffloadSupport.DEFAULT_UNSUPPORTED;
            }
        };
    }
}
