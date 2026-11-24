package dev.aika.match;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.AudioDeviceInfo;
import android.os.Build;
import java.util.List;

/**
 * Experimental source-output isolation using public volume APIs.
 * This silences the whole media stream, not one source application. The caller must
 * route translated speech to an independent voice stream and verify captured PCM.
 */
final class OriginalAudioIsolation {
    private static final String STORE="aika-original-audio";
    private static final String PENDING="pendingRestore",VOLUME="originalMediaVolume",MUTED="originalMediaMuted";
    private static OriginalAudioIsolation owner;
    private final AudioManager audio;
    private final SharedPreferences saved;
    private Lease lease;
    private boolean active;
    private int targetId;
    private String failure="";

    OriginalAudioIsolation(Context context) {
        Context application=context.getApplicationContext();
        audio=(AudioManager)application.getSystemService(Context.AUDIO_SERVICE);
        saved=application.getSharedPreferences(STORE,Context.MODE_PRIVATE);
    }

    /** Call only after both live setup and an audible source-capture check succeed. */
    boolean begin() {
        synchronized(OriginalAudioIsolation.class) {
            if(active&&owner==this)return true;
            failure="";
            if(owner!=null){failure="Another Aika session is controlling media sound.";return false;}
            if(audio==null){failure="Android audio settings are unavailable.";return false;}
            if(saved.getBoolean(PENDING,false)&&!restoreJournal(audio,saved)){
                failure="Original sound could not be restored. Reopen Aika before trying isolation again.";return false;
            }
            try {
                if(audio.isVolumeFixed()||audio.getStreamMinVolume(AudioManager.STREAM_MUSIC)>0){
                    failure="This device does not allow the media stream to be silenced.";return false;
                }
                if(!allowedMode(audio)){
                    failure="Original-audio isolation is unavailable during a call or communication session.";return false;
                }
                AudioDeviceInfo target=isolationOutput(audio);
                if(target==null){failure=UNSUPPORTED_OUTPUT;return false;}
                targetId=target.getId();
                if(audio.getStreamVolume(AudioManager.STREAM_VOICE_CALL)<=0){
                    failure="Raise the voice/call playback volume before enabling isolation.";return false;
                }
                int current=audio.getStreamVolume(AudioManager.STREAM_MUSIC),maximum=audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                lease=new Lease(current,maximum,audio.isStreamMute(AudioManager.STREAM_MUSIC));
                boolean committed=saved.edit().putInt(VOLUME,current).putBoolean(MUTED,lease.originallyMuted)
                        .putBoolean(PENDING,true).commit();
                if(!lease.arm(committed)){
                    failure="Aika could not save the original volume. Media sound was not changed.";
                    saved.edit().clear().commit();lease=null;return false;
                }
                owner=this;
                // The stream mute flag covers every output, so plugging or unplugging a device cannot leave one stuck at 0.
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,AudioManager.ADJUST_MUTE,0);
                if(!audio.isStreamMute(AudioManager.STREAM_MUSIC))throw new IllegalStateException("Media did not mute");
                active=true;return true;
            }catch(RuntimeException error){
                // A setter can fail after a partial change. The committed journal permits rollback.
                if(owner==this){restoreJournal(audio,saved);owner=null;}
                if(lease!=null)lease.finish();lease=null;active=false;
                failure="Android could not isolate original audio. Reopen Aika if media sound needs restoring.";
                return false;
            }
        }
    }

    boolean isActive(){synchronized(OriginalAudioIsolation.class){return active&&owner==this;}}
    /** Revalidate routing while active, without overriding a later user or device choice. */
    boolean remainsSafe(){
        synchronized(OriginalAudioIsolation.class){
            if(!active||owner!=this)return false;
            try{
                if(!allowedMode(audio)){failure="A call or communication session started.";return false;}
                if(!audio.isStreamMute(AudioManager.STREAM_MUSIC)){failure="Original media was unmuted.";return false;}
                if(audio.getStreamVolume(AudioManager.STREAM_VOICE_CALL)<=0){failure="The voice playback volume is zero.";return false;}
                AudioDeviceInfo target=isolationOutput(audio);
                if(target==null||target.getId()!=targetId){failure="Audio output changed (Bluetooth or headphones).";return false;}
                return true;
            }catch(RuntimeException error){failure="Android could not verify the isolated audio route.";return false;}
        }
    }
    /**
     * Fallback for volume-up at the top of the range: Android unmutes without a level change, so no broadcast says so.
     * Mute again, put the level back, and return 1. 0 means nothing absorbed. Polled every 500 ms.
     */
    int absorbVolumeKey(){
        synchronized(OriginalAudioIsolation.class){
            if(!active||owner!=this||lease==null)return 0;
            try{
                if(audio.isStreamMute(AudioManager.STREAM_MUSIC))return 0;
                resetOriginalLevel();
                return audio.isStreamMute(AudioManager.STREAM_MUSIC)?1:0;
            }catch(RuntimeException error){return 0;}
        }
    }

    /**
     * A volume key moves media's hidden level (down stays muted, up also unmutes); the volume-changed broadcast
     * reports it. Put the level back, re-mute, and return the signed steps for the translation volume.
     * Level 0 is ignored: muting itself reports 0, which read as many down-presses (53% fell to 10%).
     * ponytail: if the 500 ms poll catches an up-press before its broadcast arrives, that press counts twice.
     */
    int absorbVolumeChange(int level){
        synchronized(OriginalAudioIsolation.class){
            if(!active||owner!=this||lease==null||level<=0||level==lease.originalVolume)return 0;
            try{
                int delta=level-lease.originalVolume;
                resetOriginalLevel();
                return delta;
            }catch(RuntimeException error){return 0;}
        }
    }

    // ponytail: setStreamVolume may unmute for a moment before the re-mute; a few ms of original can leak.
    private void resetOriginalLevel(){
        audio.setStreamVolume(AudioManager.STREAM_MUSIC,lease.originalVolume,0);
        if(!audio.isStreamMute(AudioManager.STREAM_MUSIC))audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,AudioManager.ADJUST_MUTE,0);
    }
    String failureMessage(){synchronized(OriginalAudioIsolation.class){return failure;}}

    /** Restore only while we still own the applied zero; preserve later user volume changes. */
    void restore() {
        synchronized(OriginalAudioIsolation.class) {
            if(owner!=this)return;
            boolean restored=restoreJournal(audio,saved);
            owner=null;active=false;if(lease!=null)lease.finish();lease=null;
            if(!restored)failure="Original media volume could not be restored. Reopen Aika to try recovery.";
        }
    }

    /** Process-death recovery; must not interfere with a still-active in-process session. */
    static boolean recover(Context context) {
        synchronized(OriginalAudioIsolation.class) {
            if(owner!=null)return true;
            Context application=context.getApplicationContext();
            AudioManager manager=(AudioManager)application.getSystemService(Context.AUDIO_SERVICE);
            SharedPreferences journal=application.getSharedPreferences(STORE,Context.MODE_PRIVATE);
            return restoreJournal(manager,journal);
        }
    }

    static final String UNSUPPORTED_OUTPUT="On Bluetooth or this audio output, the original can't be muted. Both voices play.";

    /**
     * Outputs that can carry the call-stream voice while media is muted. Bluetooth is excluded: on the S23 FE,
     * Android sent the call-stream voice away from the A2DP earbuds, so the listener heard nothing.
     */
    static boolean supportedOutput(int type){
        switch(type){
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER:case AudioDeviceInfo.TYPE_WIRED_HEADSET:case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
            case AudioDeviceInfo.TYPE_USB_HEADSET:return true;
            default:return false;
        }
    }

    private static volatile boolean callModeOwned;
    static boolean ownsCallMode(){return callModeOwned;}
    static final int NONE=0,BLUETOOTH=1,WIRED=2,USB=3,SPEAKER=4;
    /** Groups a device by where the listener hears it, so a call link and a music link of the same earbuds match. */
    static int callCategory(int type){
        switch(type){
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:case AudioDeviceInfo.TYPE_BLUETOOTH_SCO:case AudioDeviceInfo.TYPE_BLE_HEADSET:case AudioDeviceInfo.TYPE_BLE_SPEAKER:return BLUETOOTH;
            case AudioDeviceInfo.TYPE_WIRED_HEADSET:case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:return WIRED;
            case AudioDeviceInfo.TYPE_USB_HEADSET:return USB;
            case AudioDeviceInfo.TYPE_BUILTIN_SPEAKER:return SPEAKER;
            default:return NONE;
        }
    }
    /** Where the listener is: the device media plays on (Android 13+), else earbuds over headphones over speaker. */
    static int desiredCategory(AudioManager audio){
        if(Build.VERSION.SDK_INT>=33&&!callModeOwned){
            List<AudioDeviceInfo> media=audio.getAudioDevicesForAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build());
            if(media!=null&&media.size()==1&&callCategory(media.get(0).getType())!=NONE)return callCategory(media.get(0).getType());
        }
        int best=SPEAKER;
        for(AudioDeviceInfo device:audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)){
            int category=callCategory(device.getType());
            if(category!=NONE&&category<best)best=category;
        }
        return best;
    }
    private static boolean allowedMode(AudioManager audio){
        int mode=audio.getMode();
        return mode==AudioManager.MODE_NORMAL||(mode==AudioManager.MODE_IN_COMMUNICATION&&callModeOwned);
    }

    /**
     * Call mode for muting the original. Outside a call, Samsung ignores a preferred speaker for call-type audio
     * (the voice went to the earpiece), and on Bluetooth music and voice share one link. In call mode Android
     * routes the voice to the chosen device: speaker, wired headset or the earbuds' call link. Media is muted
     * separately, and the volume keys control the call stream, which is the translated voice.
     * ponytail: not journaled; AudioService resets the mode and communication device if our process dies.
     */
    static boolean enterCallMode(AudioManager audio){
        synchronized(OriginalAudioIsolation.class){
            if(callModeOwned)return true;
            if(audio==null||Build.VERSION.SDK_INT<31||audio.getMode()!=AudioManager.MODE_NORMAL)return false;
            int wanted=desiredCategory(audio);
            AudioDeviceInfo link=null;StringBuilder seen=new StringBuilder();
            for(AudioDeviceInfo device:audio.getAvailableCommunicationDevices()){seen.append(device.getType()).append(' ');if(link==null&&callCategory(device.getType())==wanted)link=device;}
            StringBuilder outputs=new StringBuilder();for(AudioDeviceInfo device:audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS))outputs.append(device.getType()).append(' ');
            android.util.Log.i("AikaRoute","call mode wanted="+wanted+" commDevices=["+seen+"] outputs=["+outputs+"] chosen="+(link==null?"none":link.getType()));
            if(link==null)return false;
            try{
                audio.setMode(AudioManager.MODE_IN_COMMUNICATION);
                if(!audio.setCommunicationDevice(link)){audio.setMode(AudioManager.MODE_NORMAL);return false;}
                callModeOwned=true;return true;
            }catch(RuntimeException error){
                try{audio.clearCommunicationDevice();if(audio.getMode()==AudioManager.MODE_IN_COMMUNICATION)audio.setMode(AudioManager.MODE_NORMAL);}catch(RuntimeException ignored){}
                return false;
            }
        }
    }

    /** Leaves call mode only if Veylo entered it; never resets a real phone call's mode. */
    static void exitCallMode(AudioManager audio){
        synchronized(OriginalAudioIsolation.class){
            if(!callModeOwned||audio==null)return;
            callModeOwned=false;
            try{audio.clearCommunicationDevice();if(audio.getMode()==AudioManager.MODE_IN_COMMUNICATION)audio.setMode(AudioManager.MODE_NORMAL);}catch(RuntimeException ignored){}
        }
    }

    /** The one device media currently plays on, if supported; translated voice is routed to the same device. In call mode, the call link. */
    static AudioDeviceInfo isolationOutput(AudioManager audio){
        if(audio==null)return null;
        if(callModeOwned&&Build.VERSION.SDK_INT>=31){
            // Null once the listener moves (earbuds or headphones connect or disconnect), which ends the mute safely.
            AudioDeviceInfo link=audio.getCommunicationDevice();
            return link!=null&&callCategory(link.getType())!=NONE&&callCategory(link.getType())==desiredCategory(audio)?link:null;
        }
        if(Build.VERSION.SDK_INT>=33){
            List<AudioDeviceInfo> media=audio.getAudioDevicesForAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build());
            if(media==null||media.size()!=1)return null;
            AudioDeviceInfo device=media.get(0);
            return supportedOutput(device.getType())?device:null;
        }
        // Android 10-12 cannot report the media route: keep the original speaker-only rule there.
        AudioDeviceInfo speaker=null;
        for(AudioDeviceInfo device:audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)){
            if(externalOutput(device.getType()))return null;
            if(device.getType()==AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)speaker=device;
        }
        return speaker;
    }

    static boolean externalOutput(int type){
        switch(type){
            case AudioDeviceInfo.TYPE_WIRED_HEADSET:case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
            case AudioDeviceInfo.TYPE_USB_HEADSET:case AudioDeviceInfo.TYPE_USB_DEVICE:case AudioDeviceInfo.TYPE_USB_ACCESSORY:
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:case AudioDeviceInfo.TYPE_BLUETOOTH_SCO:
            case AudioDeviceInfo.TYPE_BLE_HEADSET:case AudioDeviceInfo.TYPE_BLE_SPEAKER:case AudioDeviceInfo.TYPE_BLE_BROADCAST:
            case AudioDeviceInfo.TYPE_HEARING_AID:case AudioDeviceInfo.TYPE_HDMI:case AudioDeviceInfo.TYPE_HDMI_ARC:
            case AudioDeviceInfo.TYPE_HDMI_EARC:case AudioDeviceInfo.TYPE_LINE_ANALOG:case AudioDeviceInfo.TYPE_LINE_DIGITAL:
            case AudioDeviceInfo.TYPE_DOCK:return true;
            default:return false;
        }
    }

    private static boolean restoreJournal(AudioManager manager,SharedPreferences journal) {
        if(!journal.getBoolean(PENDING,false))return true;
        if(manager==null)return false;
        try {
            int original=journal.getInt(VOLUME,-1),maximum=manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            if(original<0||original>maximum)return false;
            Lease recovery=new Lease(original,maximum,journal.getBoolean(MUTED,false));recovery.arm(true);
            if(recovery.shouldRestore(manager.getStreamVolume(AudioManager.STREAM_MUSIC),manager.isStreamMute(AudioManager.STREAM_MUSIC))){
                if(recovery.originallyMuted){
                    if(!manager.isStreamMute(AudioManager.STREAM_MUSIC))manager.adjustStreamVolume(AudioManager.STREAM_MUSIC,AudioManager.ADJUST_MUTE,0);
                }else{
                    manager.adjustStreamVolume(AudioManager.STREAM_MUSIC,AudioManager.ADJUST_UNMUTE,0);
                    // Also covers journals written by older builds that silenced media with volume 0.
                    if(manager.getStreamVolume(AudioManager.STREAM_MUSIC)!=recovery.originalVolume)manager.setStreamVolume(AudioManager.STREAM_MUSIC,recovery.originalVolume,0);
                    if(manager.isStreamMute(AudioManager.STREAM_MUSIC)||manager.getStreamVolume(AudioManager.STREAM_MUSIC)!=recovery.originalVolume)return false;
                }
            }
            return journal.edit().clear().commit();
        }catch(RuntimeException error){return false;}
    }

    /** Pure ownership rules are runnable on the build JVM without an Android runtime. */
    static final class Lease {
        final int originalVolume;
        final boolean originallyMuted;
        private boolean journaled,finished;
        Lease(int original,int maximum,boolean muted){
            if(maximum<0||original<0||original>maximum)throw new IllegalArgumentException("Invalid media volume");
            originalVolume=original;originallyMuted=muted;
        }
        boolean arm(boolean journalCommitted){if(finished)return false;journaled=journalCommitted;return journaled;}
        /** Restore while media is still silenced by us (muted, or level 0 from older builds); a later user unmute/raise wins. */
        boolean shouldRestore(int currentVolume,boolean currentlyMuted){return journaled&&!finished&&(currentlyMuted||currentVolume==0);}
        void finish(){finished=true;}
    }
}
