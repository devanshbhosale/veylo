package dev.aika.match;

import android.util.Base64;
import android.os.SystemClock;
import android.os.Handler;
import android.os.Looper;
import android.media.AudioManager;
import org.json.JSONArray;
import org.json.JSONObject;
import org.java_websocket.client.WebSocketClient;
import org.java_websocket.drafts.Draft_6455;
import org.java_websocket.handshake.ServerHandshake;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.charset.CodingErrorAction;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicBoolean;

/** Constrained Gemini session. No permanent provider key or match content is persisted. */
final class LiveTranslateSession implements AutoCloseable {
    interface Listener {
        void ready();
        void transcript(String english,String translated,boolean complete);
        void status(String message);
        void failure(String message);
        void playing(boolean active);
    }
    private final Listener listener;
    private final JSONObject setup;
    private final WebSocketClient socket;
    private final LivePcmPlayer audio;
    private final AtomicBoolean closed=new AtomicBoolean();
    private volatile boolean ready;
    private final byte[] input=new byte[3200];
    private int pending;
    private final LiveTranscriptState transcriptState=new LiveTranscriptState();
    private final long started=SystemClock.elapsedRealtime();
    private boolean firstAudio;
    private long uploadBlockedAt=-1;
    private final Handler watchdog=new Handler(Looper.getMainLooper());
    private final Runnable setupTimeout=()->{if(!ready&&!closed.get())fail("Live connection setup timed out. Check network and retry.");};

    LiveTranslateSession(JSONObject ticket,Listener listener) throws Exception {
        this(ticket,listener,false,null);
    }

    LiveTranslateSession(JSONObject ticket,Listener listener,boolean communicationAudio,AudioManager routing) throws Exception {
        this.listener=listener;
        if(ticket.optInt("inputSampleRate")!=16000||ticket.optInt("outputSampleRate")!=24000||ticket.optInt("channels")!=1||!"pcm_s16le".equals(ticket.optString("encoding")))throw new IllegalArgumentException("Unsupported live audio format");
        URI endpoint=URI.create(ticket.getString("websocketUrl"));
        if(!"wss".equals(endpoint.getScheme())||!"generativelanguage.googleapis.com".equals(endpoint.getHost())||endpoint.getPort()!=-1||endpoint.getUserInfo()!=null||endpoint.getQuery()!=null||endpoint.getFragment()!=null||!"/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContentConstrained".equals(endpoint.getPath()))throw new IllegalArgumentException("Unexpected live endpoint");
        String token=ticket.getString("token");
        if(!token.startsWith("auth_tokens/")||token.length()>4120||token.matches(".*[\\s\\x00-\\x1f].*"))throw new IllegalArgumentException("Invalid temporary session token");
        setup=ticket.getJSONObject("setup");
        if(!"models/gemini-3.5-live-translate-preview".equals(setup.optString("model")))throw new IllegalArgumentException("Unexpected live model");
        String language=DemoLanguages.require(ticket.getString("language"));
        JSONObject generation=setup.getJSONObject("generationConfig"),translation=generation.getJSONObject("translationConfig");
        if(!language.equals(translation.optString("targetLanguageCode"))||translation.optBoolean("echoTargetLanguage",true)
                ||!"[\"AUDIO\"]".equals(generation.getJSONArray("responseModalities").toString())
                ||!setup.has("inputAudioTranscription")||!setup.has("outputAudioTranscription"))throw new IllegalArgumentException("Unexpected live configuration");
        URI uri=URI.create(endpoint.toString()+"?access_token="+URLEncoder.encode(token,"UTF-8"));
        audio=new LivePcmPlayer(new LivePcmPlayer.Listener(){
            public void activity(boolean active){if(!closed.get())listener.playing(active);}
            public void failure(String message){fail(message);}
        },communicationAudio,routing);
        socket=new WebSocketClient(uri,new Draft_6455(Collections.emptyList(),1024*1024),Collections.emptyMap(),10000){
            @Override public void onOpen(ServerHandshake handshake){try{send(new JSONObject().put("setup",setup).toString());}catch(Exception error){fail("Live session setup failed.");}}
            @Override public void onMessage(String message){receive(message);}
            @Override public void onMessage(ByteBuffer bytes){try{if(bytes.remaining()>1024*1024)throw new IllegalArgumentException();receive(StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(bytes).toString());}catch(Exception error){fail("Live service returned an unsupported binary event.");}}
            @Override public void onClose(int code,String reason,boolean remote){if(!closed.get())fail("Live connection ended. Restart to reconnect; no old audio will be replayed.");}
            @Override public void onError(Exception error){if(!closed.get())fail("Live connection failed. Check network and demo access.");}
        };
        socket.setConnectionLostTimeout(20);socket.setTcpNoDelay(true);
    }

    void connect(){if(closed.get())return;audio.start();if(closed.get())return;watchdog.postDelayed(setupTimeout,15000);socket.connect();}
    boolean isReady(){return ready&&!closed.get();}
    void mute(boolean muted){audio.mute(muted);}
    void setVolume(int percent){audio.setVolume(percent);}

    synchronized void sendPcm(byte[] pcm) {
        if(!isReady())return;
        try {
            if(socket.hasBufferedData()){
                long now=SystemClock.elapsedRealtime();if(uploadBlockedAt<0)uploadBlockedAt=now;
                if(now-uploadBlockedAt>=1000){fail("Upload fell behind. Restart to return to current commentary.");return;}
            }else uploadBlockedAt=-1;
            for(int offset=0;offset<pcm.length;) {
                int length=Math.min(input.length-pending,pcm.length-offset);System.arraycopy(pcm,offset,input,pending,length);pending+=length;offset+=length;
                if(pending==input.length){
                    JSONObject blob=new JSONObject().put("data",Base64.encodeToString(input,Base64.NO_WRAP)).put("mimeType","audio/pcm;rate=16000");
                    socket.send(new JSONObject().put("realtimeInput",new JSONObject().put("audio",blob)).toString());pending=0;
                }
            }
        }catch(Exception error){fail("Live audio upload ended. Restart to reconnect.");}
    }

    synchronized void endInput() {
        if(!isReady())return;
        try {
            if(pending>0){byte[] tail=new byte[pending];System.arraycopy(input,0,tail,0,pending);socket.send(new JSONObject().put("realtimeInput",new JSONObject().put("audio",new JSONObject().put("data",Base64.encodeToString(tail,Base64.NO_WRAP)).put("mimeType","audio/pcm;rate=16000"))).toString());pending=0;}
            socket.send(new JSONObject().put("realtimeInput",new JSONObject().put("audioStreamEnd",true)).toString());
        }catch(Exception error){fail("Live audio input could not finish.");}
    }

    private synchronized void receive(String message) {
        if(closed.get())return;
        try {
            if(message.length()>1024*1024)throw new IllegalArgumentException();
            JSONObject event=new JSONObject(message);
            if(event.has("error")){fail("Live translation is unavailable or its free quota was reached. Stop and retry later.");return;}
            if(event.has("setupComplete")){ready=true;watchdog.removeCallbacks(setupTimeout);listener.ready();return;}
            if(event.has("goAway")){listener.status("Live connection will renew soon. Restart if it ends; old audio will not replay.");}
            JSONObject content=event.optJSONObject("serverContent");if(content==null)return;
            if(content.optBoolean("interrupted")){audio.flush();listener.transcript("","",true);}
            JSONObject source=content.optJSONObject("inputTranscription"),target=content.optJSONObject("outputTranscription");
            LiveTranscriptState.Update update=transcriptState.update(source==null?null:source.optString("text"),source!=null&&source.optBoolean("finished"),
                    target==null?null:target.optString("text"),target!=null&&target.optBoolean("finished"),
                    content.optBoolean("generationComplete"),content.optBoolean("waitingForInput"),content.optBoolean("turnComplete"),content.optBoolean("interrupted"),SystemClock.elapsedRealtime());
            if(update!=null)listener.transcript(update.english,update.translated,update.complete);
            JSONObject turn=content.optJSONObject("modelTurn");JSONArray parts=turn==null?null:turn.optJSONArray("parts");
            if(parts!=null)for(int index=0;index<parts.length();index++){
                JSONObject part=parts.optJSONObject(index),data=part==null?null:part.optJSONObject("inlineData");
                if(data!=null){
                    if(!"audio/pcm;rate=24000".equals(data.optString("mimeType")))throw new IllegalArgumentException();
                    String encoded=data.optString("data");if(encoded.length()>256000)throw new IllegalArgumentException();
                    byte[] bytes=Base64.decode(encoded,Base64.DEFAULT);audio.offer(bytes);
                    if(transcriptState.audioWithoutFreshText(SystemClock.elapsedRealtime()))listener.status("Translated speech is arriving; waiting for current caption text from the live service.");
                    if(!firstAudio){firstAudio=true;listener.status("Live translated audio · first bytes in "+String.format(java.util.Locale.US,"%.1f s",(SystemClock.elapsedRealtime()-started)/1000.0));}
                }
            }
        }catch(Exception error){fail("Live service returned an unsupported event. Stop and restart the session.");}
    }

    private synchronized void fail(String message){if(closed.compareAndSet(false,true)){ready=false;pending=0;java.util.Arrays.fill(input,(byte)0);transcriptState.clear();watchdog.removeCallbacks(setupTimeout);audio.close();if(socket!=null)socket.close();listener.failure(message);}}
    @Override public synchronized void close(){if(closed.compareAndSet(false,true)){ready=false;pending=0;java.util.Arrays.fill(input,(byte)0);transcriptState.clear();watchdog.removeCallbacks(setupTimeout);audio.close();socket.close();}}
}
