package dev.aika.match;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Bounded decoded-PCM conversion. Encoding values are Android AudioFormat constants. */
public final class DemoPcm {
    private DemoPcm() {}
    public static int bytesPerSample(int encoding) {
        switch (encoding) {
            case 2: return 2; // ENCODING_PCM_16BIT
            case 3: return 1; // ENCODING_PCM_8BIT
            case 4: case 22: return 4; // FLOAT / PCM_32BIT
            case 21: return 3; // PCM_24BIT_PACKED
            default: throw new IllegalArgumentException("Unsupported decoded PCM format");
        }
    }
    public static int readMono(ByteBuffer source,int channels,int encoding,short[] output) {
        if(channels<1||channels>8||output==null||output.length==0)throw new IllegalArgumentException("Invalid audio channels or buffer");
        int stride=channels*bytesPerSample(encoding);
        if(source.remaining()%stride!=0)throw new IllegalArgumentException("Incomplete decoded PCM frame");
        source.order(ByteOrder.LITTLE_ENDIAN);
        int frames=Math.min(output.length,source.remaining()/stride);
        for(int frame=0;frame<frames;frame++) {
            double mixed=0;
            for(int channel=0;channel<channels;channel++) {
                switch(encoding) {
                    case 2:mixed+=source.getShort();break;
                    case 3:mixed+=((source.get()&255)-128)*256;break;
                    case 4:float value=source.getFloat();mixed+=Float.isNaN(value)?0:Math.max(-1,Math.min(1,value))*32768;break;
                    case 21:int packed=(source.get()&255)|((source.get()&255)<<8)|(source.get()<<16);mixed+=packed>>8;break;
                    case 22:mixed+=source.getInt()>>16;break;
                    default:throw new IllegalArgumentException("Unsupported decoded PCM format");
                }
            }
            output[frame]=(short)Math.max(Short.MIN_VALUE,Math.min(Short.MAX_VALUE,Math.round(mixed/channels)));
        }
        return frames;
    }
}
