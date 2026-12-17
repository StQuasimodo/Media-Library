package io.mycinema.tv;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class PlaybackVersionPolicyTest {
    private static QuarkCloudVersions.Version version(int width,int height,int bitrate,String codec,String protocol){
        return new QuarkCloudVersions.Version("high",protocol,codec,"aac","服务端提供地址",width,height,2,bitrate,30);
    }

    @Test public void recommendationUsesSizeBitrateProtocolAndDeviceEvidence(){
        QuarkCloudVersions.Version hd=version(1280,720,3_500_000,"h264","HLS");
        QuarkCloudVersions.Version fullHd=version(1920,1080,8_000_000,"h264","HLS");
        QuarkCloudVersions.Version highRate=version(1920,1080,16_000_000,"h264","HLS");
        QuarkCloudVersions.Version ultra=version(3840,2160,8_000_000,"hevc","HLS");
        QuarkCloudVersions.Version unsupported=version(4096,2160,4_000_000,"h264","MP4");
        assertSame(fullHd,PlaybackVersionPolicy.recommend(Arrays.asList(hd,highRate,fullHd,ultra,unsupported),
            12,version->version.codec.equals("h264")));
        assertSame(hd,PlaybackVersionPolicy.recommend(Arrays.asList(fullHd,hd),0,version->true));
        assertNull(PlaybackVersionPolicy.recommend(Collections.singletonList(fullHd),2,version->true));
    }
}
