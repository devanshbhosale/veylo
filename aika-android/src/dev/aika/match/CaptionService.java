package dev.aika.match;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.media.*;
import android.media.projection.*;
import android.os.*;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.util.Base64;
import android.view.*;
import android.widget.*;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public class CaptionService extends Service {
    private static final String ORIGIN="https://aika-marathi.vercel.app";
    private static final String CHANNEL="aika-captions";
    private static volatile boolean sessionActive,demoCodeRejected;
    private static volatile String sessionAction="",userStatus="";
    private String endingMessage="Stopped.";
    public static boolean isSessionActive(){return sessionActive;}
    public static String getSessionAction(){return sessionAction;}
    public static String getUserStatus(){return userStatus;}
    public static boolean isDemoCodeRejected(){return demoCodeRejected;}
    private void stopTranslation(){++generation;cleanupSession();stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();}
    private void showUserStatus(String message){userStatus=message;if(island!=null)island.setSessionStatus(message);}
    private String friendlyFailure(String message){
        String value=message==null?"":message.toLowerCase(Locale.ROOT);
        if(value.contains("demo access code")||value.contains("demo_access_required")){demoCodeRejected=true;return "Check your demo code in Settings.";}
        if(value.contains("quota")||value.contains("session limit"))return "Demo limit reached. Try again later.";
        if(value.contains("sharing")||value.contains("permission"))return "Audio sharing ended. Start again.";
        if(value.contains("audio output"))return "Use the phone speaker, headphones or Bluetooth, then start again.";
        if(value.contains("network")||value.contains("connection")||value.contains("connect"))return "Connection lost. Stop and start again.";
        return "Translation stopped. Try again.";
    }
    private final Handler main=new Handler(Looper.getMainLooper());
    private final AtomicBoolean running=new AtomicBoolean(false);
    private SharedPreferences volumePreferences;
    private volatile int speechVolumePercent=100;
    private final SharedPreferences.OnSharedPreferenceChangeListener volumePreferenceListener=(preferences,key)->{
        if("speechVolumePercent".equals(key))applySpeechVolume(preferences.getInt(key,100));
    };
    private final Set<HttpURLConnection> connections=ConcurrentHashMap.newKeySet();
    private volatile int generation=0;
    private volatile boolean voiceEnabled=false, recordingActive=false;
    private boolean selfTest=false, silenceAdvice=false;
    private CaptureHealth captureHealth;
    private long captureStarted;
    private int captureRate=44100;
    private volatile boolean liveMode,demoMode;
    private String language="mr",demoCode="";
    private volatile LiveTranslateSession liveSession;
    private int liveGeneration,reconnectAttempts;
    private boolean sourceMuteRequested,sourceCaptureVerified,sessionSpeechIsolation,muteUnavailable;
    private long sourceMutedAt;
    private OriginalAudioIsolation originalAudio;
    private final Object demoInputLock=new Object();
    private StreamingPcm demoResampler;
    private int demoRate;
    public final class LocalBinder extends Binder { public CaptionService service(){return CaptionService.this;} }
    private ExecutorService captureThread, network;
    private AudioRecord recorder;
    private MediaProjection projection;
    private MediaProjection.Callback projectionCallback;
    private IslandOverlay island;
    private TextView caption, original, state, meter, mode, voiceState;
    private TextToSpeech tts;
    private boolean ttsReady;
    private MediaPlayer testPlayer;
    private static final String[] EN={"The bowler comes in.","A full delivery outside off stump.","The batter drives through the covers.","That is four runs.","A wonderful shot.","The captain moves a fielder to the boundary.","Here comes the next ball.","A slower delivery this time.","The batter takes a single.","The crowd is enjoying this contest."};
    private static final String[] MR={"गोलंदाज चेंडू टाकण्यासाठी धावत येतो.","ऑफ स्टंपच्या बाहेर फुल लेंथचा चेंडू.","फलंदाजाने कव्हर्समधून सुंदर ड्राइव्ह मारला.","चार धावा!","अप्रतिम फटका!","कर्णधाराने एका क्षेत्ररक्षकाला सीमारेषेवर पाठवले.","आता पुढचा चेंडू.","यावेळी कमी वेगाचा चेंडू.","फलंदाजाने एक धाव घेतली.","प्रेक्षक या सामन्याचा आनंद घेत आहेत."};

    @Override public void onCreate(){
        super.onCreate();
        volumePreferences=getSharedPreferences("aika-preferences",0);
        speechVolumePercent=Math.max(0,Math.min(100,volumePreferences.getInt("speechVolumePercent",100)));
        volumePreferences.registerOnSharedPreferenceChangeListener(volumePreferenceListener);
    }

    private void saveSpeechVolume(int percent){
        volumePreferences.edit().putInt("speechVolumePercent",Math.max(0,Math.min(100,percent))).apply();
    }

    private void applySpeechVolume(int percent){
        speechVolumePercent=Math.max(0,Math.min(100,percent));
        LiveTranslateSession active=liveSession;if(active!=null)active.setVolume(speechVolumePercent);
        if(speechVolumePercent==0&&tts!=null)tts.stop();
        if(island!=null)island.setSpeechVolumeControl(speechVolumePercent,this::saveSpeechVolume);
    }

    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        if(intent==null || "STOP".equals(intent.getAction())) {endingMessage="Stopped.";stopTranslation();return START_NOT_STICKY;}
        int id=++generation; cleanupSession();
        if(!Settings.canDrawOverlays(this)) {stopSelf();return START_NOT_STICKY;}
        boolean preview="PREVIEW".equals(intent.getAction());
        selfTest="SELF_TEST".equals(intent.getAction());silenceAdvice=false;
        liveMode="LIVE_CAPTURE".equals(intent.getAction())||"DEMO_LIVE".equals(intent.getAction());demoMode="DEMO_LIVE".equals(intent.getAction());
        if (!preview && !selfTest && !liveMode) { stopSelf(); return START_NOT_STICKY; }
        sourceMuteRequested=liveMode&&!demoMode&&intent.getBooleanExtra("isolateOriginal",false);muteUnavailable=false;
        sourceCaptureVerified=false;sourceMutedAt=0;originalAudio=liveMode&&!demoMode?new OriginalAudioIsolation(this):null;
        if(originalAudio!=null&&!volumeKeysRegistered){
            IntentFilter volumeChanged=new IntentFilter("android.media.VOLUME_CHANGED_ACTION");
            if(Build.VERSION.SDK_INT>=33)registerReceiver(volumeKeys,volumeChanged,Context.RECEIVER_NOT_EXPORTED);else registerReceiver(volumeKeys,volumeChanged);
            volumeKeysRegistered=true;
        }
        language=DemoLanguages.require(intent.getStringExtra("language")==null?"mr":intent.getStringExtra("language"));
        demoCode=liveMode?intent.getStringExtra("demoCode"):"";if(demoCode==null)demoCode="";reconnectAttempts=0;
        voiceEnabled=!selfTest&&intent.getBooleanExtra("voice",false); running.set(true);
        endingMessage="Stopped.";demoCodeRejected=false;sessionAction=intent.getAction();sessionActive=true;
        showUserStatus(preview?"Sample · not live":selfTest?"Checking audio…":"Connecting…");
        network=Executors.newFixedThreadPool(2); captureThread=Executors.newSingleThreadExecutor();
        try {
            startNotice(preview?"Veylo · Sample":selfTest?"Veylo · Checking audio":demoMode?"Veylo · Video translation":"Veylo · Translating audio",!preview&&!demoMode);
            makeOverlay(preview);
            if(preview)tts=new TextToSpeech(this,result->{ if(current(id) && result==TextToSpeech.SUCCESS && tts!=null){
                tts.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
                configureLocalVoice();
            } });
            if(preview) playPrepared(id,0);
            else if(demoMode){mode.setText("Single-audio demo · connecting");meter.setText("Original audio feeds translation only");startLiveSession(id);}
            else beginCapture(intent,id);
        } catch(RuntimeException error) { android.util.Log.e("AikaCapture","Capture start failed",error);fail("Capture start failed: "+error.getClass().getSimpleName()+". "+error.getMessage()); }
        return START_NOT_STICKY;
    }

    private void startNotice(String title,boolean capturing){
        NotificationManager notifications=(NotificationManager)getSystemService(NOTIFICATION_SERVICE);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL,"Veylo translation",NotificationManager.IMPORTANCE_LOW));
        Intent stop=new Intent(this,CaptionService.class).setAction("STOP");
        PendingIntent stopAction=PendingIntent.getService(this,2,stop,PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent open=PendingIntent.getActivity(this,1,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        int icon=getResources().getIdentifier("ic_stat_veylo","drawable",getPackageName());
        Notification notification=new Notification.Builder(this,CHANNEL).setSmallIcon(icon==0?android.R.drawable.ic_dialog_info:icon).setContentTitle(title).setContentText("Tap Stop to end this session").setOngoing(true).setContentIntent(open).addAction(new Notification.Action.Builder(null,"Stop",stopAction).build()).build();
        int type=capturing?ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION|ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK:ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE|ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK;
        startForeground(1,notification,Build.VERSION.SDK_INT>=34?type:(capturing?ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION:0));
    }

    private void makeOverlay(boolean preview) {
        island=new IslandOverlay(this,preview,selfTest,voiceEnabled,checked->{voiceEnabled=checked;if(liveMode){LiveTranslateSession active=liveSession;if(checked&&active!=null&&sessionSpeechIsolation!=(sourceMuteRequested&&!demoMode)){reconnectAttempts=0;startLiveSession(generation);}else if(active!=null)active.mute(!checked);if(!checked)restoreOriginalSound();}else if(!checked)stopSpeech();},this::stopTranslation);
        caption=island.caption;original=island.original;state=island.state;meter=island.meter;mode=island.mode;voiceState=island.voiceState;
        island.setSpeechVolumeControl(speechVolumePercent,this::saveSpeechVolume);
        island.setSessionStatus(userStatus);
        island.setLanguage(language);
        if(liveMode)island.setOnLanguageChange(selected->{if(!running.get()||language.equals(selected))return;language=DemoLanguages.require(selected);getSharedPreferences("aika-preferences",0).edit().putString("language",language).apply();reconnectAttempts=0;island.clearCaption();startLiveSession(generation);});
        if(liveMode&&!demoMode)island.setOriginalAudioControl(sourceMuteRequested,enabled->{
            if(!running.get()||sourceMuteRequested==enabled)return;
            restoreOriginalSound();sourceMuteRequested=enabled;
            getSharedPreferences("aika-preferences",0).edit().putBoolean("isolateOriginal",enabled).apply();
            reconnectAttempts=0;startLiveSession(generation);
        });
        island.show();
    }

    private void playPrepared(int id,int index) {
        if(!current(id))return;
        if(index>=EN.length){state.setText("Prepared replay finished. Tap Stop to close Veylo.");return;}
        String translated=DemoLanguages.preview(language,index);if(translated==null)translated=MR[index];
        stopSpeech();caption.setText(translated);original.setText(EN[index]);
        speakLocal(translated,id);
        main.postDelayed(()->playPrepared(id,index+1),5000);
    }

    private void beginCapture(Intent intent,int id) {
        MediaProjectionManager manager=(MediaProjectionManager)getSystemService(MEDIA_PROJECTION_SERVICE);
        Intent data=intent.getParcelableExtra("projectionData");
        if(data==null){fail("Sharing permission was missing. Start live capture again.");return;}
        projection=manager.getMediaProjection(intent.getIntExtra("resultCode",Activity.RESULT_CANCELED),data);
        if(projection==null){fail("Sharing was not approved.");return;}
        projectionCallback=new MediaProjection.Callback(){@Override public void onStop(){if(current(id)&&recordingActive)fail("Android ended audio sharing. Reopen Veylo to start a new session.");}};
        projection.registerCallback(projectionCallback,main);
        AudioPlaybackCaptureConfiguration.Builder rules=new AudioPlaybackCaptureConfiguration.Builder(projection).addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_GAME).addMatchingUsage(AudioAttributes.USAGE_UNKNOWN);
        if(selfTest)rules.addMatchingUid(android.os.Process.myUid());else rules.excludeUid(android.os.Process.myUid());
        AudioFormat format=new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(44100).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build();
        int minimum=AudioRecord.getMinBufferSize(44100,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT);
        if(minimum<0)throw new IllegalStateException("44100 Hz mono recording is unavailable: "+minimum);
        recorder=new AudioRecord.Builder().setAudioFormat(format).setBufferSizeInBytes(Math.max(minimum*4,88200)).setAudioPlaybackCaptureConfig(rules.build()).build();
        if(recorder.getState()!=AudioRecord.STATE_INITIALIZED){fail("Android could not create the audio capture session.");return;}
        recorder.startRecording();
        if(recorder.getRecordingState()!=AudioRecord.RECORDSTATE_RECORDING)throw new IllegalStateException("AudioRecord did not enter recording state");
        captureRate=recorder.getSampleRate();captureStarted=SystemClock.elapsedRealtime();captureHealth=new CaptureHealth(captureStarted,captureRate);recordingActive=true;
        android.util.Log.i("AikaCapture","Started id="+id+" selfTest="+selfTest+" rate="+captureRate+" channels="+recorder.getChannelCount());
        final AudioRecord activeRecorder=recorder;
        captureThread.execute(()->recordLoop(activeRecorder,id));
        monitorInput(id);
        if(selfTest){startCaptureTest(id);return;}
        startLiveSession(id);
    }

    private void monitorInput(int id){
        if(!current(id)||!recordingActive||captureHealth==null)return;
        CaptureHealth.Snapshot input=captureHealth.snapshot(SystemClock.elapsedRealtime());String title;
        switch(input.status){case NO_FRAMES:title="No PCM frames received";break;case STALLED:title="Audio reads stalled";break;case SILENT:title=input.peakAbs==0?"Zero captured audio":"No current audio";break;case LOW_SIGNAL:title="Quiet input (below speech gate)";break;case AUDIBLE:title="Audio detected";break;default:title="Waiting for PCM frames";}
        AudioRecordingConfiguration active=recorder==null?null:recorder.getActiveRecordingConfiguration();
        if(active!=null&&active.isClientSilenced())title="Android silenced this recorder";
        meter.setText(title+"\nPCM "+input.samplesRead+" · RMS "+String.format(Locale.US,"%.4f",input.lastRms)+" · "+captureRate+" Hz");
        if(!selfTest&&!silenceAdvice&&SystemClock.elapsedRealtime()-captureStarted>8000&&input.peakAbs==0){silenceAdvice=true;status(id,"No captured sound yet. Try entire-screen sharing, then run Test audio capture to compare.");showUserStatus("No audio detected. Play a video or try another app.");}
        monitorOriginalSound(id,input,active!=null&&active.isClientSilenced());
        main.postDelayed(()->monitorInput(id),500);
    }

    /** While the original is muted, volume keys step the translated voice by 10%; keys never take it below 10%. */
    private void changeSpeechVolumeByKeys(int id,int steps){
        int value=Math.min(100,Math.max(Math.min(speechVolumePercent,10),speechVolumePercent+10*steps));
        saveSpeechVolume(value);
        status(id,"Volume keys now set translation volume · "+value+"%");showUserStatus("Translation volume "+value+"%");
    }
    // Hidden but long-standing system broadcast; the only public signal for volume-down while media is muted.
    private final BroadcastReceiver volumeKeys=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent){
            OriginalAudioIsolation isolation=originalAudio;
            if(isolation==null||intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE",-1)!=AudioManager.STREAM_MUSIC)return;
            int steps=isolation.absorbVolumeChange(intent.getIntExtra("android.media.EXTRA_VOLUME_STREAM_VALUE",-1));
            if(steps!=0)changeSpeechVolumeByKeys(generation,steps);
        }
    };
    private boolean volumeKeysRegistered;

    private void restoreOriginalSound(){
        if(originalAudio!=null)originalAudio.restore();sourceMutedAt=0;sourceCaptureVerified=false;
    }
    private void rejectOriginalIsolation(int id,String reason){
        // Session-only stop: the saved "Mute original sound" choice belongs to the user's own taps.
        restoreOriginalSound();sourceMuteRequested=false;OriginalAudioIsolation.exitCallMode((AudioManager)getSystemService(AUDIO_SERVICE));
        if(island!=null)island.setOriginalAudioEnabled(false);
        if(reason.toLowerCase(Locale.ROOT).contains("audio output")){
            // Earbuds or headphones changed: keep translating without muting; restart so voice plays as normal media.
            muteUnavailable=true;status(id,reason+" Original sound is back; translated voice keeps playing.");
            reconnectAttempts=0;startLiveSession(id);return;
        }
        voiceEnabled=false;if(island!=null)island.setVoiceEnabled(false);
        LiveTranslateSession active=liveSession;if(active!=null)active.mute(true);
        status(id,reason+" Original media is restored; translated speech is muted to avoid overlapping voices.");
        showUserStatus("Voice is off. Check sound in Settings.");
    }
    private void monitorOriginalSound(int id,CaptureHealth.Snapshot input,boolean silenced){
        if(!current(id)||!liveMode||demoMode||originalAudio==null)return;
        LiveTranslateSession active=liveSession;
        if(!sourceMuteRequested||!voiceEnabled||active==null||!active.isReady()){restoreOriginalSound();return;}
        long now=SystemClock.elapsedRealtime();
        if(originalAudio.isActive()&&(silenced||input.status==CaptureHealth.Status.NO_FRAMES||input.status==CaptureHealth.Status.STALLED)){
            rejectOriginalIsolation(id,"Android capture stopped or was silenced.");return;
        }
        if(!originalAudio.isActive()){
            if(input.lastRms<=CaptureHealth.AUDIBLE_THRESHOLD)return;
            if(speechVolumePercent==0){rejectOriginalIsolation(id,"Voice volume is 0%. Raise voice volume first.");return;}
            if(!originalAudio.begin()){rejectOriginalIsolation(id,originalAudio.failureMessage());return;}
            sourceMutedAt=now;sourceCaptureVerified=false;
            status(id,"Original media muted. Checking that English capture continues; translation uses the call voice volume.");
            return;
        }
        int steps=originalAudio.absorbVolumeKey();
        if(steps>0)changeSpeechVolumeByKeys(id,steps);
        else if(speechVolumePercent==0){rejectOriginalIsolation(id,"Voice volume is 0%. Raise voice volume first.");return;}
        if(!originalAudio.remainsSafe()){rejectOriginalIsolation(id,originalAudio.failureMessage());return;}
        if(!sourceCaptureVerified&&now-sourceMutedAt>=600&&input.lastReadMs>=sourceMutedAt+600&&input.lastRms>0){
            sourceCaptureVerified=true;status(id,"Original media muted; source audio still reaches translation.");
        }else if(!sourceCaptureVerified&&now-sourceMutedAt>=3500){
            rejectOriginalIsolation(id,"No usable capture was observed after muting.");
        }
    }

    private void startCaptureTest(int id){
        try(android.content.res.AssetFileDescriptor source=getAssets().openFd("capture-self-test.wav")){
            testPlayer=new MediaPlayer();testPlayer.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_ALL).build());
            testPlayer.setDataSource(source.getFileDescriptor(),source.getStartOffset(),source.getLength());
            testPlayer.setOnPreparedListener(media->{if(current(id)&&recordingActive&&testPlayer==media)media.start();});
            testPlayer.setOnErrorListener((media,what,extra)->{if(current(id))fail("Self-test sample playback failed: "+what+"/"+extra);return true;});testPlayer.prepareAsync();
            main.postDelayed(()->finishCaptureTest(id),12000);
        }catch(Exception error){fail("Self-test sample failed: "+error.getMessage());}
    }

    private void finishCaptureTest(int id){
        if(!current(id)||captureHealth==null)return;
        CaptureHealth.Snapshot result=captureHealth.snapshot(SystemClock.elapsedRealtime());
        releaseCapture();stopTestPlayer();startNotice("Veylo · Audio check finished",false);
        boolean signal=result.peakAbs>CaptureHealth.AUDIBLE_THRESHOLD;
        mode.setText(signal?"SELF-TEST PASSED":"SELF-TEST: NO USABLE AUDIO");
        caption.setText(signal?"ऑडिओ कॅप्चर तपासणी यशस्वी.":"ऑडिओ कॅप्चरमध्ये आवाज मिळाला नाही.");
        original.setText("Prepared diagnostic result, not match commentary.");
        meter.setText("PCM "+result.samplesRead+" · peak "+String.format(Locale.US,"%.1f%%",result.peakAbs*100));
        status(id,signal?"Veylo captured its sample. Stop, then compare Live capture in YouTube.":"Veylo could not capture its own permitted sample. Report this result with the PCM count.");
        showUserStatus(signal?"Audio check passed.":"No audio detected. Try another player.");
    }

    private void recordLoop(AudioRecord active,int id) {
        final int sourceRate=captureRate;final CaptureHealth health=captureHealth;
        short[] block=new short[1024];
        StreamingPcm livePcm=new StreamingPcm(sourceRate);
        try {
            while(current(id)&&recordingActive) {
                int count=active.read(block,0,block.length,AudioRecord.READ_BLOCKING);
                if(count<0)throw new IOException("AudioRecord.read returned "+count);
                if(count==0)continue;
                long now=SystemClock.elapsedRealtime();
                health.record(block,count,now);
                if(selfTest)continue;
                LiveTranslateSession session = liveSession;
                if (session != null && session.isReady()) session.sendPcm(livePcm.accept(block, count));
            }
        }catch(Exception error){if(current(id)&&recordingActive){android.util.Log.e("AikaCapture","Read failed id="+id,error);main.post(()->{if(current(id)&&recordingActive)fail("Audio capture ended: "+error.getMessage());});}}
    }

    private void configureLocalVoice(){
        ttsReady=false;if(tts==null)return;tts.setLanguage(DemoLanguages.locale(language));
        Set<android.speech.tts.Voice> available=tts.getVoices();
        if(available!=null)for(android.speech.tts.Voice item:available)if(language.equals(item.getLocale().getLanguage())&&!item.isNetworkConnectionRequired()){tts.setVoice(item);ttsReady=true;break;}
    }
    private void startLiveSession(int id){
        if(!current(id)||!liveMode)return;
        AudioManager routing=(AudioManager)getSystemService(AUDIO_SERVICE);
        if(!sourceMuteRequested||demoMode)OriginalAudioIsolation.exitCallMode(routing);
        else{
            // Call mode routes the voice to the speaker, headphones or earbuds; a stale route (listener moved) is rebuilt.
            if(OriginalAudioIsolation.ownsCallMode()&&OriginalAudioIsolation.isolationOutput(routing)==null)OriginalAudioIsolation.exitCallMode(routing);
            if(!OriginalAudioIsolation.enterCallMode(routing)&&OriginalAudioIsolation.isolationOutput(routing)==null){
                // No call route (Android 11 or older with earbuds, or an unsupported output): skip muting; voice plays as media.
                sourceMuteRequested=false;muteUnavailable=true;if(island!=null)island.setOriginalAudioEnabled(false);
            }
        }
        final int epoch=++liveGeneration;final String selected=language,code=demoCode;final boolean isolateSpeech=sourceMuteRequested&&!demoMode;
        restoreOriginalSound();
        LiveTranslateSession old=liveSession;liveSession=null;if(old!=null)old.close();
        synchronized(demoInputLock){demoResampler=null;demoRate=0;}
        stopSpeech();island.clearCaption();island.setSpeechActive(false);mode.setText("Live translation · connecting · "+DemoLanguages.name(selected));
        status(id,"Connecting a free live session. Captured content is temporary.");
        showUserStatus("Connecting…");
        network.execute(()->{
            try {
                JSONObject ticket=jsonRequest("/api/live-token",new JSONObject().put("language",selected).put("demoCode",code));
                if(!current(id)||epoch!=liveGeneration)return;
                if(!selected.equals(ticket.optString("language")))throw new IOException("The live service returned a different language.");
                final LiveTranslateSession session=new LiveTranslateSession(ticket,new LiveTranslateSession.Listener(){
                    private boolean valid(){return current(id)&&epoch==liveGeneration;}
                    public void ready(){main.post(()->{if(!valid())return;reconnectAttempts=0;mode.setText("Live translation · connected · "+DemoLanguages.name(selected));voiceState.setText("Only "+DemoLanguages.name(selected)+" translated speech is generated.");showUserStatus(demoMode?"Ready to play.":"Now play audio in another app.");CaptionService.this.status(id,demoMode?"Original playback is muted inside the demo player.":sourceMuteRequested?"Waiting for audible source before testing original-media mute.":muteUnavailable?OriginalAudioIsolation.UNSUPPORTED_OUTPUT:"Original media mute is off. Both original and translated speech can be audible.");if(muteUnavailable&&!demoMode)showUserStatus("Bluetooth: original can't be muted. Both voices play.");else if(OriginalAudioIsolation.ownsCallMode())showUserStatus("Call mode: translation only. Volume buttons set its volume.");});}
                    public void transcript(String english,String translated,boolean complete){main.post(()->{if(!valid())return;original.setText(english);if(!translated.isEmpty()){island.updateCaption(translated,complete);showUserStatus("Translating");}else if(complete)island.clearCaption();});}
                    public void status(String message){if(valid()){CaptionService.this.status(id,message);if(message.contains("waiting for current caption"))main.post(()->{if(valid())showUserStatus("Voice is playing. Waiting for subtitles.");});}}
                    public void playing(boolean active){main.post(()->{if(valid()){island.setSpeechActive(active);if(active)showUserStatus("Translating");}});}
                    public void failure(String message){main.post(()->{if(!valid())return;restoreOriginalSound();liveSession=null;island.clearCaption();island.setSpeechActive(false);mode.setText("Live translation paused");CaptionService.this.status(id,message);showUserStatus(friendlyFailure(message));if(retryable(message))scheduleReconnect(id);});}
                },isolateSpeech,(AudioManager)getSystemService(AUDIO_SERVICE));
                main.post(()->{if(!current(id)||epoch!=liveGeneration){session.close();return;}liveSession=session;sessionSpeechIsolation=isolateSpeech;session.setVolume(speechVolumePercent);session.mute(!voiceEnabled);session.connect();});
            }catch(Exception error){main.post(()->{
                if(!current(id)||epoch!=liveGeneration)return;restoreOriginalSound();island.clearCaption();
                android.util.Log.w("AikaLive","Live setup failed",error);
                String friendly=friendlyFailure(error.getMessage());
                // Raw exception text can name hosts; users see the mapped message only.
                // Mid-reconnect, a dead network (DNS, timeout) gets the next backoff step; code/quota errors do not.
                if(reconnectAttempts>0&&!demoCodeRejected&&!friendly.startsWith("Demo limit")&&scheduleReconnect(id))return;
                mode.setText("Live translation unavailable");showUserStatus(friendly);status(id,"Live setup failed. Check demo access and network.");
            });}
        });
    }
    private static boolean retryable(String message){return message.contains("connection")||message.contains("fell behind")||message.contains("upload ended");}
    private static final int[] RECONNECT_DELAYS_MS={2000,5000,10000,20000};
    /** Backoff spans ~37 s so a short network drop can recover; returns false once attempts are used up. */
    private boolean scheduleReconnect(int id){
        if(reconnectAttempts>=RECONNECT_DELAYS_MS.length)return false;
        int delay=RECONNECT_DELAYS_MS[reconnectAttempts++];
        showUserStatus("Reconnecting…");status(id,"Reconnecting to current commentary ("+reconnectAttempts+"/"+RECONNECT_DELAYS_MS.length+")…");
        main.postDelayed(()->{if(current(id))startLiveSession(id);},delay);
        return true;
    }
    public boolean isDemoActive(){return running.get()&&demoMode;}
    public boolean isDemoReady(){LiveTranslateSession active=liveSession;return isDemoActive()&&active!=null&&active.isReady();}
    public void feedDemoPcm(short[] pcm,int count,int sourceRate){
        LiveTranslateSession active=liveSession;if(!isDemoActive()||active==null||!active.isReady())return;
        synchronized(demoInputLock){if(demoResampler==null||demoRate!=sourceRate){demoResampler=new StreamingPcm(sourceRate);demoRate=sourceRate;}active.sendPcm(demoResampler.accept(pcm,count));}
    }
    public void endDemoInput(){LiveTranslateSession active=liveSession;if(isDemoActive()&&active!=null)active.endInput();}

    private void speakLocal(String text,int id){
        if(!current(id)||!voiceEnabled)return;
        if(ttsReady && tts!=null){if(speechVolumePercent>0&&!tts.isSpeaking()){Bundle parameters=new Bundle();parameters.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME,StreamingPcm.gain(speechVolumePercent));tts.speak(text,TextToSpeech.QUEUE_FLUSH,parameters,"aika-"+System.currentTimeMillis());}voiceState.setText("Installed "+DemoLanguages.name(language)+" phone voice");}
        else voiceState.setText("No installed voice for this language. Captions stay on.");
    }

    private JSONObject jsonRequest(String path,JSONObject body)throws Exception{return new JSONObject(new String(request(path,body,64000),java.nio.charset.StandardCharsets.UTF_8));}
    private byte[] request(String path,JSONObject body,int limit)throws Exception {
        HttpURLConnection connection=(HttpURLConnection)new URL(ORIGIN+path).openConnection();connections.add(connection);
        try {
            connection.setConnectTimeout(10000);connection.setReadTimeout(25000);connection.setInstanceFollowRedirects(false);
            if(body!=null){connection.setRequestMethod("POST");connection.setDoOutput(true);connection.setRequestProperty("Content-Type","application/json");byte[] bytes=body.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);connection.setFixedLengthStreamingMode(bytes.length);try(OutputStream out=connection.getOutputStream()){out.write(bytes);}}
            int code=connection.getResponseCode();InputStream input=code>=200&&code<300?connection.getInputStream():connection.getErrorStream();
            ByteArrayOutputStream out=new ByteArrayOutputStream();if(input!=null)try(InputStream in=input){byte[] bytes=new byte[4096];int count;while((count=in.read(bytes))!=-1){if(out.size()+count>limit)throw new IOException("Response was too large");out.write(bytes,0,count);}}
            if(code<200||code>=300){String message="Service unavailable ("+code+")";try{message=new JSONObject(out.toString("UTF-8")).getJSONObject("error").optString("message",message);}catch(Exception ignored){}throw new IOException(message);}
            return out.toByteArray();
        }finally{connections.remove(connection);connection.disconnect();}
    }
    private boolean current(int id){return running.get()&&generation==id;}
    private void status(int id,String value){main.post(()->{if(current(id)){state.setText(value);getSharedPreferences("aika-status",0).edit().putString("lastStatus",value).apply();}});}
    private void fail(String message){getSharedPreferences("aika-status",0).edit().putString("lastStatus",message).apply();endingMessage=friendlyFailure(message);showUserStatus(endingMessage);Toast.makeText(this,endingMessage,Toast.LENGTH_LONG).show();stopTranslation();}
    private void stopSpeech(){if(tts!=null)tts.stop();}
    private void stopTestPlayer(){if(testPlayer!=null){try{testPlayer.stop();}catch(Exception ignored){}testPlayer.release();testPlayer=null;}}
    private void releaseCapture(){recordingActive=false;if(recorder!=null){try{recorder.stop();}catch(Exception ignored){}recorder.release();recorder=null;}if(projection!=null){if(projectionCallback!=null)projection.unregisterCallback(projectionCallback);projection.stop();projection=null;}}
    private void cleanupSession(){
        running.set(false);sessionActive=false;sessionAction="";userStatus=endingMessage;restoreOriginalSound();
        OriginalAudioIsolation.exitCallMode((AudioManager)getSystemService(AUDIO_SERVICE));
        if(volumeKeysRegistered){try{unregisterReceiver(volumeKeys);}catch(IllegalArgumentException ignored){}volumeKeysRegistered=false;}sessionSpeechIsolation=false;++liveGeneration;LiveTranslateSession live=liveSession;liveSession=null;if(live!=null)live.close();demoCode="";synchronized(demoInputLock){demoResampler=null;demoRate=0;}stopSpeech();main.removeCallbacksAndMessages(null);
        releaseCapture();stopTestPlayer();captureHealth=null;
        for(HttpURLConnection connection:connections)connection.disconnect();connections.clear();
        if(captureThread!=null)captureThread.shutdownNow();if(network!=null)network.shutdownNow();
        if(tts!=null){tts.shutdown();tts=null;}ttsReady=false;
        if(island!=null){island.dismiss();island=null;}
    }
    @Override public void onDestroy(){if(volumePreferences!=null)volumePreferences.unregisterOnSharedPreferenceChangeListener(volumePreferenceListener);++generation;cleanupSession();stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy();}
    @Override public IBinder onBind(Intent intent){return new LocalBinder();}
    @Override public void onConfigurationChanged(android.content.res.Configuration config){super.onConfigurationChanged(config);if(island!=null)island.onConfigurationChanged();}
}
