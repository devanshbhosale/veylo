package dev.aika.match;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.SystemClock;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** One bounded, memory-only PCM stream. Only its playback thread releases AudioTrack. */
final class LivePcmPlayer implements AutoCloseable {
    interface Listener { void activity(boolean playing); void failure(String message); }
    private static final int MAX_PENDING=24000*2*3;
    private final Object lock=new Object();
    private static final class Frame { final byte[] bytes;final long revision;Frame(byte[] bytes,long revision){this.bytes=bytes;this.revision=revision;} }
    private final ArrayBlockingQueue<Frame> queue=new ArrayBlockingQueue<>(48);
    private final Listener listener;
    private final boolean communicationAudio;
    private final AudioManager routing;
    private final Thread thread;
    private volatile boolean closed,muted;
    private int queuedBytes;
    private AudioTrack track;
    private float volume=1f;
    private long revision;

    LivePcmPlayer(Listener listener) {
        this(listener,false,null);
    }
    LivePcmPlayer(Listener listener,boolean communicationAudio,AudioManager routing) {
        this.listener=listener;
        this.communicationAudio=communicationAudio;this.routing=routing;
        thread=new Thread(this::play,"aika-live-audio");
    }
    void start(){if(!closed)thread.start();}

    void offer(byte[] bytes) {
        if(bytes==null||bytes.length==0)return;
        synchronized(lock) {
            if(closed||muted||bytes.length>MAX_PENDING)return;
            // Backlog over 3 s: drop the stale speech and stay live instead of ending the session.
            if(queuedBytes+bytes.length>MAX_PENDING||queue.remainingCapacity()==0)clearLocked();
            if(!queue.offer(new Frame(bytes,revision)))return;
            queuedBytes+=bytes.length;
        }
    }

    void mute(boolean value) {
        synchronized(lock){muted=value;clearLocked();}
    }

    void setVolume(int percent) {
        synchronized(lock){
            volume=StreamingPcm.gain(percent);
            if(track!=null)track.setVolume(volume);
        }
    }

    void flush() { synchronized(lock){clearLocked();} }
    private void clearLocked() {
        revision++;queue.clear();queuedBytes=0;
        if(track!=null){try{track.pause();track.flush();}catch(IllegalStateException ignored){}}
    }

    private void play() {
        AudioTrack output=null;boolean active=false;int carry=-1;long frames=0,seenRevision=-1,routeDeadline=0;
        AudioDeviceInfo target=null;
        try {
            if(communicationAudio){
                int mode=routing==null?-1:routing.getMode();
                if(mode!=AudioManager.MODE_NORMAL&&!(mode==AudioManager.MODE_IN_COMMUNICATION&&OriginalAudioIsolation.ownsCallMode()))throw new IllegalStateException("Muting the original is unavailable during a call.");
                target=OriginalAudioIsolation.isolationOutput(routing);
                if(target==null)throw new IllegalStateException(OriginalAudioIsolation.UNSUPPORTED_OUTPUT);
            }
            int minimum=AudioTrack.getMinBufferSize(24000,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT);
            if(minimum<=0)throw new IllegalStateException("PCM output is unavailable");
            output=new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder().setUsage(communicationAudio?AudioAttributes.USAGE_VOICE_COMMUNICATION:AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(24000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(Math.max(minimum,4800)).setTransferMode(AudioTrack.MODE_STREAM).build();
            if(output.getState()!=AudioTrack.STATE_INITIALIZED)throw new IllegalStateException("PCM output is unavailable");
            if(communicationAudio&&!output.setPreferredDevice(target))throw new IllegalStateException("Translated voice could not be sent to the current speaker or headphones.");
            synchronized(lock){if(closed)return;output.setVolume(volume);track=output;}
            while(!closed) {
                Frame frame=queue.poll(100,TimeUnit.MILLISECONDS);byte[] chunk=frame==null?null:frame.bytes;
                long token;
                synchronized(lock) {
                    token=revision;
                    if(seenRevision!=token){carry=-1;frames=0;seenRevision=token;if(active){active=false;listener.activity(false);}}
                    if(frame!=null&&frame.revision!=token)continue;
                    if(chunk!=null)queuedBytes=Math.max(0,queuedBytes-chunk.length);
                    if(closed)break;
                    if(muted)continue;
                }
                if(chunk==null) {
                    if(communicationAudio&&routeDeadline>0)verifyRoute(output,target,routeDeadline);
                    if(active&&Integer.toUnsignedLong(output.getPlaybackHeadPosition())>=frames){active=false;listener.activity(false);}
                    continue;
                }
                byte[] pcm;
                if(carry>=0){pcm=new byte[chunk.length+1];pcm[0]=(byte)carry;System.arraycopy(chunk,0,pcm,1,chunk.length);}else pcm=chunk;
                int count=pcm.length&~1;carry=pcm.length>count?pcm[count]&255:-1;
                if(count==0)continue;
                synchronized(lock) {
                    if(closed||muted||revision!=token)continue;
                    output.play();
                    if(communicationAudio&&routeDeadline==0)routeDeadline=SystemClock.elapsedRealtime()+5000;
                    if(!active){active=true;listener.activity(true);}
                }
                for(int offset=0;offset<count&&!closed;) {
                    int written;
                    synchronized(lock){
                        if(closed||muted||revision!=token)break;
                        // A short nonblocking write shares the flush lock, so retired bytes cannot queue after mute.
                        written=output.write(pcm,offset,Math.min(1024,count-offset),AudioTrack.WRITE_NON_BLOCKING);
                    }
                    if(written<0)throw new IllegalStateException("PCM output failed");
                    if(written==0){Thread.sleep(4);continue;}
                    if(communicationAudio)verifyRoute(output,target,routeDeadline);
                    offset+=written;frames+=written/2;
                }
            }
        } catch(InterruptedException ignored) { Thread.currentThread().interrupt(); }
        catch(RuntimeException error) {
            // Our own IllegalStateException messages are written for users; anything else stays generic.
            String reason=error instanceof IllegalStateException&&error.getMessage()!=null?error.getMessage()+" ":"";
            if(!closed)listener.failure(reason+"Translated audio playback is unavailable. Restart the session or turn off Mute original sound.");
        }
        finally {
            synchronized(lock){track=null;queue.clear();queuedBytes=0;}
            if(output!=null){try{output.pause();output.flush();}catch(IllegalStateException ignored){}output.release();}
            if(active)listener.activity(false);
        }
    }

    /** Translated voice must play where the muted media plays: same speaker, headphones or earbuds. */
    private static void verifyRoute(AudioTrack output,AudioDeviceInfo target,long deadline){
        // A Bluetooth call link takes a moment to connect, so a wrong or missing route only fails after the deadline.
        AudioDeviceInfo actual=output.getRoutedDevice();
        if(actual!=null&&actual.getType()==target.getType())return;
        if(SystemClock.elapsedRealtime()<=deadline)return;
        android.util.Log.w("AikaRoute","voice route target="+target.getType()+" actual="+(actual==null?"none":actual.getType()));
        throw new IllegalStateException(actual==null?"The audio output for translated voice could not be checked.":"Translated voice went to a different audio output.");
    }

    @Override public void close(){synchronized(lock){closed=true;clearLocked();}thread.interrupt();}
}
