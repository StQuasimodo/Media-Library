package io.mycinema.tv;

import android.media.MediaCodecInfo;
import android.media.MediaCodecList;

import java.util.List;
import java.util.Locale;

final class PlaybackVersionPolicy {
    interface DecoderSupport { boolean supports(QuarkCloudVersions.Version version); }

    static QuarkCloudVersions.Version recommend(List<QuarkCloudVersions.Version> versions,double measured,
                                                DecoderSupport support){
        return recommend(versions,measured,support,null);
    }

    static QuarkCloudVersions.Version recommend(List<QuarkCloudVersions.Version> versions,double measured,
                                                DecoderSupport support,DeviceCapabilityProfile profile){
        // Leave room for peaks, audio, HTTP overhead and contention with other traffic.
        double budget=measured>=1.0?measured*0.72:4.0;
        QuarkCloudVersions.Version best=null;
        QuarkCloudVersions.Version fallback=null;
        for(QuarkCloudVersions.Version version:versions){
            if(!version.canTrial()||version.width<=0||version.height<=0||version.bitrate<=0
                    ||version.bitrate>budget*1_000_000||!support.supports(version))continue;
            if(fallback==null||pixels(version)>pixels(fallback)
                    ||pixels(version)==pixels(fallback)&&version.bitrate<fallback.bitrate)fallback=version;
            if(profile!=null&&profile.isPenalized(version.codec,version.height))continue;
            if(best==null||pixels(version)>pixels(best)
                    ||pixels(version)==pixels(best)&&version.bitrate<best.bitrate)best=version;
        }
        return best!=null?best:fallback;
    }

    private static int pixels(QuarkCloudVersions.Version version){return version.width*version.height;}

    static DecoderSupport advertised(){
        MediaCodecInfo[] found;
        try{found=new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos();}
        catch(RuntimeException unavailable){found=new MediaCodecInfo[0];}
        final MediaCodecInfo[] decoders=found;
        return version->{
            String type=mime(version.codec);
            if(type==null)return false;
            boolean demanding=version.height>1080||(!type.equals("video/avc")&&version.height>720);
            for(MediaCodecInfo decoder:decoders){
                if(decoder.isEncoder()||demanding&&genericDecoder(decoder.getName()))continue;
                try{
                    MediaCodecInfo.VideoCapabilities video=decoder.getCapabilitiesForType(type).getVideoCapabilities();
                    if(video==null)continue;
                    if(version.fps>0?video.areSizeAndRateSupported(version.width,version.height,version.fps)
                        :video.isSizeSupported(version.width,version.height))return true;
                }catch(RuntimeException ignored){/* An incomplete vendor codec declaration is not evidence. */}
            }
            return false;
        };
    }

    private static boolean genericDecoder(String name){
        String lower=name.toLowerCase(Locale.ROOT);
        return lower.startsWith("omx.google.")||lower.startsWith("c2.android.")||lower.contains("ffmpeg")
            ||lower.contains(".sw.")||lower.contains("software");
    }

    private static String mime(String codec){
        switch(codec){
            case "h264":case "avc":case "avc1":return "video/avc";
            case "h265":case "hevc":case "hvc1":case "hev1":return "video/hevc";
            case "av1":case "av01":return "video/av01";
            case "vp9":case "vp09":return "video/x-vnd.on2.vp9";
            case "vp8":return "video/x-vnd.on2.vp8";
            case "mpeg2":return "video/mpeg2";
            case "mpeg4":return "video/mp4v-es";
            default:return null;
        }
    }
}
