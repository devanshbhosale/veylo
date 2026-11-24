package dev.aika.match;

import java.io.ByteArrayOutputStream;

/** Continuous area-average resampling. Block boundaries do not reset the sample clock. */
final class StreamingPcm {
    private final int sourceRate;
    private int weight;
    private long sum;

    /** Slider percent to amplitude on a 40 dB loudness scale; linear percent made 50% sound almost full. */
    static float gain(int percent) {
        int value=Math.max(0,Math.min(100,percent));
        return value==0?0f:(float)Math.pow(10,(value-100)*0.4/20);
    }

    StreamingPcm(int sourceRate) {
        if(sourceRate<8000||sourceRate>192000)throw new IllegalArgumentException("Unsupported PCM rate");
        this.sourceRate=sourceRate;
    }

    byte[] accept(short[] input,int count) {
        if(input==null||count<0||count>input.length||count>sourceRate)
            throw new IllegalArgumentException("Use a bounded PCM block");
        ByteArrayOutputStream output=new ByteArrayOutputStream(count*32000/sourceRate+4);
        for(int index=0;index<count;index++) {
            int remaining=16000;
            while(remaining>0) {
                int portion=Math.min(remaining,sourceRate-weight);
                sum+=(long)input[index]*portion;weight+=portion;remaining-=portion;
                if(weight==sourceRate) {
                    int sample=(int)Math.round(sum/(double)sourceRate);
                    output.write(sample&255);output.write((sample>>8)&255);
                    sum=0;weight=0;
                }
            }
        }
        return output.toByteArray();
    }
}
