package dev.aika.match;

import java.io.ByteArrayOutputStream;
import java.util.Arrays;

public final class StreamingPcmTest {
    public static void main(String[] args) throws Exception {
        for(int rate:new int[]{8000,16000,44100,48000}) {
            short[] source=new short[rate];
            for(int i=0;i<source.length;i++)source[i]=(short)(Math.sin(i*.07)*20000);
            byte[] whole=new StreamingPcm(rate).accept(source,source.length);
            StreamingPcm stream=new StreamingPcm(rate);ByteArrayOutputStream pieces=new ByteArrayOutputStream();
            for(int offset=0;offset<source.length;) {
                int count=Math.min(317,source.length-offset);
                pieces.write(stream.accept(Arrays.copyOfRange(source,offset,offset+count),count));offset+=count;
            }
            assert whole.length==32000 : "One second must remain one second";
            assert Arrays.equals(whole,pieces.toByteArray()) : "Block boundaries must not change samples";
            short[] constant=new short[rate];Arrays.fill(constant,(short)-12345);
            byte[] output=new StreamingPcm(rate).accept(constant,constant.length);
            assert (short)((output[0]&255)|(output[1]<<8))==-12345 : "Little-endian signed PCM";
        }
        StreamingPcm stream=new StreamingPcm(44100);long bytes=0;
        for(int i=0;i<1000;i++)bytes+=stream.accept(new short[1024],1024).length;
        assert bytes==(1024000L*16000/44100)*2 : "Continuous sample clock must not drift";
        assert StreamingPcm.gain(0)==0f && StreamingPcm.gain(100)==1f && StreamingPcm.gain(150)==1f : "Volume ends stay silent and full";
        assert Math.abs(StreamingPcm.gain(50)-0.1f)<0.001f : "50% is -20 dB, not -6 dB";
        for(int p=1;p<100;p++)assert StreamingPcm.gain(p)<StreamingPcm.gain(p+1) : "Volume curve rises monotonically";
        System.out.println("StreamingPcm: volume curve, duration, partition continuity, signed byte order and long-stream clock checks passed");
    }
}
