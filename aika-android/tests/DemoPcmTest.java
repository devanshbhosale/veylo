package dev.aika.match;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class DemoPcmTest {
    public static void main(String[] args) {
        short[] output=new short[2];
        ByteBuffer stereo=ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
        stereo.putShort((short)12000).putShort((short)-4000).putShort(Short.MIN_VALUE).putShort(Short.MIN_VALUE).flip();
        assert DemoPcm.readMono(stereo,2,2,output)==2;
        assert output[0]==4000&&output[1]==Short.MIN_VALUE;
        ByteBuffer floats=ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
        floats.putFloat(1).putFloat(1).putFloat(Float.NaN).putFloat(-1).flip();
        assert DemoPcm.readMono(floats,2,4,output)==2;
        assert output[0]==Short.MAX_VALUE&&output[1]==-16384;
        ByteBuffer packed=ByteBuffer.wrap(new byte[]{0,0,(byte)128,(byte)255,(byte)255,127});
        assert DemoPcm.readMono(packed,1,21,output)==2;
        assert output[0]==Short.MIN_VALUE&&output[1]==Short.MAX_VALUE;
        ByteBuffer unsigned=ByteBuffer.wrap(new byte[]{0,(byte)255});
        assert DemoPcm.readMono(unsigned,1,3,output)==2;
        assert output[0]==Short.MIN_VALUE&&output[1]==32512;
        ByteBuffer small=ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN);
        small.putInt(Integer.MIN_VALUE).putInt(65536).putInt(Integer.MAX_VALUE).flip();
        assert DemoPcm.readMono(small,1,22,output)==2;
        assert output[0]==Short.MIN_VALUE&&output[1]==1&&small.remaining()==4;
        assert DemoPcm.readMono(small,1,22,output)==1&&output[0]==Short.MAX_VALUE;
        boolean failed=false;try{DemoPcm.readMono(ByteBuffer.allocate(3),2,2,output);}catch(IllegalArgumentException expected){failed=true;}assert failed;
        failed=false;try{DemoPcm.bytesPerSample(999);}catch(IllegalArgumentException expected){failed=true;}assert failed;
        System.out.println("Demo PCM: bounded stereo/multiformat downmix, signed samples, float clipping and frame validation pass.");
    }
}
