package dev.aika.match;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.res.Configuration;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.VideoView;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** User-selected local video: original output stays muted; decoded English feeds translation directly. */
public final class ControlledDemoActivity extends Activity {
    private static final int PICK_VIDEO=30;
    private final Handler main=new Handler(Looper.getMainLooper());
    private volatile int generation;
    private volatile long videoPositionUs;
    private volatile CaptionService service;
    private VideoView video;
    private LinearLayout setup;
    private TextView status;
    private Button start,demoAccess;
    private Uri selected;
    private String language="mr",demoCode="";
    private boolean bound,ownedSession,prepared,playing,videoFinished,inputEnded,demoAccessRequired,observedActive;
    private long readyDeadline,drainDeadline;
    private ExecutorService decoderThread;

    private final ServiceConnection connection=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName name,IBinder binder){
            if(!ownedSession)return;
            if(!(binder instanceof CaptionService.LocalBinder)){finishSession("Couldn't start translation. Try again.");return;}
            service=((CaptionService.LocalBinder)binder).service();
        }
        @Override public void onServiceDisconnected(ComponentName name){service=null;if(ownedSession)serviceEnded();}
        @Override public void onBindingDied(ComponentName name){service=null;if(ownedSession)serviceEnded();}
    };

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        setTitle("Veylo · Translate a video");
        String requested=getIntent().getStringExtra("language");if("hi".equals(requested)||"ta".equals(requested))language=requested;
        String code=getIntent().getStringExtra("demoCode");if(code!=null)demoCode=code;
        getIntent().removeExtra("demoCode");
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(Color.rgb(15,18,17));getWindow().setNavigationBarColor(Color.rgb(15,18,17));
        LinearLayout page=new LinearLayout(this);page.setOrientation(LinearLayout.VERTICAL);page.setBackgroundColor(Color.rgb(15,18,17));setContentView(page);
        setup=new LinearLayout(this);setup.setOrientation(LinearLayout.VERTICAL);setup.setPadding(dp(18),dp(12),dp(18),dp(8));page.addView(setup);
        TextView title=text("Translate a video",22);setup.addView(title);
        TextView note=text("Choose an English video. Veylo plays only the translation.",14);setup.addView(note);
        LinearLayout controls=new LinearLayout(this);controls.setGravity(Gravity.CENTER_VERTICAL);
        Button choose=button("Choose video",v->chooseVideo());controls.addView(choose,new LinearLayout.LayoutParams(0,dp(48),1));
        start=button("Start translating",v->startDemo());start.setEnabled(false);controls.addView(start,new LinearLayout.LayoutParams(0,dp(48),1));setup.addView(controls);
        demoAccess=button("Enter demo code",v->requestDemoAccess());demoAccess.setVisibility(View.GONE);setup.addView(demoAccess,new LinearLayout.LayoutParams(-1,dp(48)));
        status=text("Choose a video to begin.",13);status.setPadding(dp(18),dp(5),dp(18),dp(8));status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);page.addView(status);
        FrameLayout frame=new FrameLayout(this);page.addView(frame,new LinearLayout.LayoutParams(-1,0,1));
        video=new VideoView(this);video.setAudioFocusRequest(AudioManager.AUDIOFOCUS_NONE);
        video.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE).build());
        frame.addView(video,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        // No media controller is attached: there is no source-volume or seek action that can desynchronize input.
    }

    private void chooseVideo(){
        finishSession(null);selected=null;start.setEnabled(false);
        Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("video/*").addCategory(Intent.CATEGORY_OPENABLE);
        pick.putExtra(Intent.EXTRA_LOCAL_ONLY,true);pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try{startActivityForResult(pick,PICK_VIDEO);}catch(RuntimeException error){status.setText("Couldn't open your videos. Try again.");}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request!=PICK_VIDEO)return;
        if(result!=RESULT_OK||data==null||data.getData()==null){status.setText("No video selected.");return;}
        Uri uri=data.getData();
        if(!"content".equals(uri.getScheme())){status.setText("Choose a video saved on your phone.");return;}
        selected=uri;start.setEnabled(!demoAccessRequired);status.setText(demoAccessRequired?"Enter a demo code to translate this video.":"Ready. Tap Start translating.");
    }

    private void startDemo(){
        if(selected==null)return;
        if(demoAccessRequired||demoCode.length()<12){requireDemoAccess("Enter a demo code to start translating.");return;}
        if(!Settings.canDrawOverlays(this)){status.setText("Allow floating controls in Veylo, then try again.");return;}
        final Uri source=selected;finishSession(null);final int id=++generation;
        prepared=false;playing=false;videoFinished=false;inputEnded=false;videoPositionUs=0;readyDeadline=SystemClock.elapsedRealtime()+20000;
        ownedSession=true;observedActive=false;start.setEnabled(false);status.setVisibility(View.VISIBLE);status.setText("Starting translation…");
        video.setOnPreparedListener(player->{
            // Mute before any start call; decoded input is read independently below the player's gain.
            player.setVolume(0f,0f);
            if(!current(id))return;prepared=true;
        });
        video.setOnCompletionListener(player->{if(current(id)){videoFinished=true;videoPositionUs=Math.max(videoPositionUs,Math.max(0,video.getDuration())*1000L);status.setVisibility(View.VISIBLE);status.setText("Finishing the translation…");}});
        video.setOnErrorListener((player,what,extra)->{if(current(id))finishSession("This video won't play. Choose another video.");return true;});
        try{
            video.setVideoURI(source);
            Intent session=new Intent(this,CaptionService.class).setAction("DEMO_LIVE").putExtra("language",language).putExtra("demoCode",demoCode).putExtra("voice",true);
            startForegroundService(session);
            bound=bindService(new Intent(this,CaptionService.class),connection,Context.BIND_AUTO_CREATE);
            if(!bound)throw new IOException("Bind failed");
            monitor(id,source);
        }catch(Exception error){finishSession("Couldn't start translation. Try again.");}
    }

    private boolean current(int id){return ownedSession&&generation==id&&!isFinishing();}
    private void monitor(int id,Uri source){
        if(!current(id))return;
        CaptionService active=service;
        if(active!=null&&active.isDemoActive())observedActive=true;
        if(observedActive&&active!=null&&CaptionService.isDemoCodeRejected()){requireDemoAccess("That demo code wasn't accepted. Enter it again.");return;}
        if(observedActive&&active!=null&&!active.isDemoActive()){serviceEnded();return;}
        if(active==null||!active.isDemoActive()||!active.isDemoReady()||!prepared){
            if(playing){video.pause();status.setVisibility(View.VISIBLE);status.setText("Reconnecting… The video will continue when ready.");}
            if(SystemClock.elapsedRealtime()>readyDeadline){finishSession("Couldn't connect. Check your internet connection and demo code.");return;}
        }else{
            readyDeadline=SystemClock.elapsedRealtime()+20000;
            if(!playing){
                playing=true;setup.setVisibility(View.GONE);status.setVisibility(View.GONE);video.start();
                decoderThread=Executors.newSingleThreadExecutor();decoderThread.execute(()->decode(source,active,id));
            }else if(!videoFinished&&!video.isPlaying()){video.start();status.setVisibility(View.GONE);}
            videoPositionUs=Math.max(0,video.getCurrentPosition())*1000L;
            if(inputEnded&&videoFinished){
                if(drainDeadline==0)drainDeadline=SystemClock.elapsedRealtime()+12000;
                if(SystemClock.elapsedRealtime()>=drainDeadline){finishSession("Finished. Tap Start translating to watch again.");return;}
            }
        }
        main.postDelayed(()->monitor(id,source),100);
    }

    private void decode(Uri uri,CaptionService active,int id){
        MediaExtractor extractor=new MediaExtractor();MediaCodec codec=null;
        try{
            extractor.setDataSource(this,uri,null);
            MediaFormat input=null;
            for(int track=0;track<extractor.getTrackCount();track++){
                MediaFormat candidate=extractor.getTrackFormat(track);String mime=candidate.getString(MediaFormat.KEY_MIME);
                if(mime!=null&&mime.startsWith("audio/")){if(candidate.containsKey("crypto-key"))throw new IOException("Protected audio is unsupported");extractor.selectTrack(track);input=candidate;break;}
            }
            if(input==null)throw new IOException("No audio track");
            String mime=input.getString(MediaFormat.KEY_MIME);codec=MediaCodec.createDecoderByType(mime);
            input.setInteger(MediaFormat.KEY_PCM_ENCODING,AudioFormat.ENCODING_PCM_16BIT);codec.configure(input,null,null,0);codec.start();
            int rate=input.getInteger(MediaFormat.KEY_SAMPLE_RATE),channels=input.getInteger(MediaFormat.KEY_CHANNEL_COUNT),encoding=AudioFormat.ENCODING_PCM_16BIT;
            validateRate(rate,channels);short[] mono=new short[Math.max(1,rate/10)];
            boolean endInput=false,endOutput=false;long sentFrames=0;MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
            while(current(id)&&!Thread.currentThread().isInterrupted()&&!endOutput){
                if(!endInput){
                    int index=codec.dequeueInputBuffer(10000);
                    if(index>=0){
                        ByteBuffer buffer=codec.getInputBuffer(index);if(buffer==null)throw new IOException("Decoder input unavailable");buffer.clear();
                        if((extractor.getSampleFlags()&MediaExtractor.SAMPLE_FLAG_ENCRYPTED)!=0)throw new IOException("Protected audio is unsupported");
                        int bytes=extractor.readSampleData(buffer,0);
                        if(bytes<0){codec.queueInputBuffer(index,0,0,0,MediaCodec.BUFFER_FLAG_END_OF_STREAM);endInput=true;}
                        else{codec.queueInputBuffer(index,0,bytes,Math.max(0,extractor.getSampleTime()),0);extractor.advance();}
                    }
                }
                int index=codec.dequeueOutputBuffer(info,10000);
                if(index==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                    MediaFormat output=codec.getOutputFormat();rate=output.getInteger(MediaFormat.KEY_SAMPLE_RATE);channels=output.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    encoding=output.containsKey(MediaFormat.KEY_PCM_ENCODING)?output.getInteger(MediaFormat.KEY_PCM_ENCODING):AudioFormat.ENCODING_PCM_16BIT;
                    validateRate(rate,channels);DemoPcm.bytesPerSample(encoding);mono=new short[Math.max(1,rate/10)];
                }else if(index>=0){
                    try{
                        ByteBuffer output=codec.getOutputBuffer(index);
                        if(info.size>0&&(info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0){
                            if(output==null||info.offset<0||info.size<0||info.offset+info.size>output.capacity())throw new IOException("Invalid decoded audio buffer");
                            output.position(info.offset);output.limit(info.offset+info.size);long consumed=0;
                            while(output.hasRemaining()&&current(id)){
                                int count=DemoPcm.readMono(output,channels,encoding,mono);
                                long target=Math.max(0,info.presentationTimeUs)+consumed*1000000/rate;
                                awaitVideo(target,active,id);
                                if(!current(id))return;active.feedDemoPcm(mono,count,rate);consumed+=count;sentFrames+=count;
                            }
                        }
                        endOutput=(info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0;
                    }finally{codec.releaseOutputBuffer(index,false);}
                }
            }
            if(current(id)&&endOutput){if(sentFrames==0)throw new IOException("No decoded audio");main.post(()->{if(current(id)){inputEnded=true;active.endDemoInput();}});}
        }catch(Exception error){
            if(current(id))main.post(()->{if(current(id))finishSession("This video's audio can't be translated. Try another video.");});
        }finally{
            if(codec!=null){try{codec.stop();}catch(RuntimeException ignored){}codec.release();}extractor.release();
        }
    }

    private void awaitVideo(long targetUs,CaptionService active,int id)throws Exception{
        long until=SystemClock.elapsedRealtime()+20000;
        while(current(id)){
            // The main-thread monitor tears down a stopped session. A brief service reset during
            // language switching must not make this worker kill the replacement connection.
            if(active.isDemoActive()&&active.isDemoReady()&&targetUs<=videoPositionUs+100000)return;
            if(SystemClock.elapsedRealtime()>until)throw new IOException("Playback stalled");
            Thread.sleep(10);
        }
    }
    private static void validateRate(int rate,int channels)throws IOException{if(rate<8000||rate>192000||channels<1||channels>8)throw new IOException("Unsupported audio format");}

    private void serviceEnded(){
        if(CaptionService.isDemoCodeRejected())requireDemoAccess("That demo code wasn't accepted. Enter it again.");
        else finishSession("Translation stopped. Tap Start translating to try again.");
    }
    private void requireDemoAccess(String message){
        demoCode="";demoAccessRequired=true;
        finishSession(message);
    }
    private void requestDemoAccess(){
        demoCode="";finishSession(null);
        startActivity(new Intent(this,MainActivity.class).putExtra("requestDemoAccess",true));
        finish();
    }

    private void finishSession(String message){
        boolean hadSession=ownedSession||bound;
        ++generation;ownedSession=false;main.removeCallbacksAndMessages(null);
        if(video!=null)video.stopPlayback();
        if(decoderThread!=null){decoderThread.shutdownNow();decoderThread=null;}
        if(bound){try{unbindService(connection);}catch(RuntimeException ignored){}bound=false;}
        service=null;if(hadSession)stopService(new Intent(this,CaptionService.class));
        playing=false;prepared=false;videoFinished=false;inputEnded=false;drainDeadline=0;videoPositionUs=0;
        if(setup!=null)setup.setVisibility(View.VISIBLE);
        if(start!=null)start.setEnabled(selected!=null&&!demoAccessRequired);
        if(demoAccess!=null)demoAccess.setVisibility(demoAccessRequired?View.VISIBLE:View.GONE);
        if(status!=null){status.setVisibility(View.VISIBLE);if(message!=null)status.setText(message);}
    }
    @Override protected void onStop(){super.onStop();if(ownedSession)finishSession("Translation stopped when you left the player. Tap Start translating to restart.");}
    @Override protected void onDestroy(){finishSession(null);demoCode="";selected=null;super.onDestroy();}
    @Override public void onConfigurationChanged(Configuration config){super.onConfigurationChanged(config);}
    private TextView text(String value,int size){TextView item=new TextView(this);item.setText(value);item.setTextColor(Color.rgb(237,244,239));item.setTextSize(size);item.setPadding(0,dp(3),0,dp(5));return item;}
    private Button button(String value,View.OnClickListener action){Button item=new Button(this);item.setText(value);item.setAllCaps(false);item.setTextColor(Color.rgb(237,244,239));item.setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.rgb(42,56,47)));item.setMinHeight(dp(48));item.setOnClickListener(action);return item;}
    private int dp(int value){return(int)(value*getResources().getDisplayMetrics().density+.5f);}
}
