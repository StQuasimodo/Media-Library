package io.mycinema.tv;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class PlaybackHealthTest {
    @Test public void upstreamRequiresActiveBufferingAndEvidence(){
        PlaybackHealth health=new PlaybackHealth();
        for(int i=0;i<3;i++)health.sample(true,false,6000,0,24,0,3000,0,0,0);
        assertEquals(PlaybackHealth.Cause.UNKNOWN,health.cause());
        for(int i=0;i<2;i++)health.sample(true,false,7500,35,24,2000,0,0,0,0);
        assertEquals(PlaybackHealth.Cause.UNKNOWN,health.cause());
        for(int i=0;i<2;i++)health.sample(true,false,7500,35,24,2000,2000,0,0,0);
        assertEquals(PlaybackHealth.Cause.UPSTREAM,health.cause());
        health.sample(false,false,7500,0,24,3000,3000,0,0,0);
        assertEquals(PlaybackHealth.Cause.UNKNOWN,health.cause());
        for(int i=0;i<2;i++)health.sample(true,false,7500,8,24,0,0,0,0,0);
        assertEquals(PlaybackHealth.Cause.UPSTREAM,health.cause());
    }

    @Test public void videoRequiresNewFrameLossAndSupply(){
        PlaybackHealth health=new PlaybackHealth();
        for(int i=0;i<3;i++)health.sample(false,true,0,8,24,0,0,0,i*15,i*15);
        assertEquals(PlaybackHealth.Cause.UNKNOWN,health.cause());
        for(int i=3;i<5;i++)health.sample(false,true,0,35,24,0,0,0,i*15,i*15);
        assertEquals(PlaybackHealth.Cause.VIDEO,health.cause());
        health.sample(false,true,0,35,24,0,0,0,60,60);
        assertEquals(PlaybackHealth.Cause.UNKNOWN,health.cause());
        health.reset();
        health.sample(false,true,0,35,24,0,0,0,15,15);
        assertEquals(PlaybackHealth.Cause.UNKNOWN,health.cause());
    }
}
