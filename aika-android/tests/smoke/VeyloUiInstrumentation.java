package dev.aika.match.smoke;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.ComponentName;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inspector.WindowInspector;
import android.widget.Button;
import android.widget.EditText;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/** Provider-free native UI checks, exclusively for the runner's disposable AVD. */
public final class VeyloUiInstrumentation extends Instrumentation {
    private static final String PACKAGE="dev.aika.match", DIAGNOSTIC="PCM_DIAGNOSTIC_FIXTURE_NOT_FOR_HOME", CODE_FIXTURE="NOT-A-REAL-DEMO-CODE";
    private final StringBuilder evidence=new StringBuilder();
    private long deadline;
    private UiAutomation automation;
    private SharedPreferences preferences;
    private AudioManager audio;
    private int mediaVolume,callVolume;
    private ServiceConnection connection;
    private volatile Object boundService;
    private volatile Throwable bindingError;
    private boolean bindingOwned;

    private interface UiCall<T>{T run() throws Exception;}
    private interface Condition{boolean check() throws Exception;}
    @Override public void onCreate(Bundle arguments){super.onCreate(arguments);start();}
    @Override public void onStart(){
        deadline=SystemClock.elapsedRealtime()+65000;boolean passed=false;
        try{
            automation=getUiAutomation();AccessibilityServiceInfo info=automation.getServiceInfo();info.flags|=AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS|AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;automation.setServiceInfo(info);
            runChecks();passed=true;
        }catch(Throwable error){record("VEYLO_UI_FAIL: "+failure(error));try{screen("veylo-failure");}catch(Throwable captureError){record("VEYLO_SCREENSHOT_FAIL: "+failure(captureError));}}
        finally{
            try{unbind();onMain(()->{getTargetContext().stopService(new Intent().setClassName(PACKAGE,PACKAGE+".CaptionService"));return null;});}catch(Throwable error){passed=false;record("VEYLO_CLEANUP_FAIL: "+failure(error));}
            try{if(automation!=null)automation.setRotation(UiAutomation.ROTATION_UNFREEZE);}catch(Throwable ignored){}
        }
        if(passed)record("VEYLO_UI_PASS: Native home, saved controls, navigation, cancelled access, prepared identity, secondary controller settings and Stop while bound passed. No provider generation. Physical touch, audible output and process-kill retention were not tested.");
        Bundle result=new Bundle();result.putString("stream",evidence.toString());finish(passed?Activity.RESULT_OK:Activity.RESULT_CANCELED,result);
    }
    private void runChecks() throws Exception{
        preferences=getTargetContext().getSharedPreferences("aika-preferences",0);
        require(preferences.edit().putBoolean("migrated",true).putString("language","hi").putInt("speechVolumePercent",75).putBoolean("voice",false).putBoolean("isolateOriginal",true).commit(),"Could not save disposable fixture preferences");
        require(getTargetContext().getSharedPreferences("aika-status",0).edit().putString("lastStatus",DIAGNOSTIC).commit(),"Could not save diagnostic fixture");
        automation.setRotation(UiAutomation.ROTATION_FREEZE_0);
        record("VEYLO_STAGE: Launching the real home with Hindi, volume75 and original-sound mute saved.");
        Activity initial=startActivitySync(new Intent().setClassName(PACKAGE,PACKAGE+".MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_CLEAR_TASK));
        require(initial!=null,"MainActivity did not launch");awaitHome(false);
        audio=(AudioManager)getTargetContext().getSystemService(android.content.Context.AUDIO_SERVICE);mediaVolume=audio.getStreamVolume(AudioManager.STREAM_MUSIC);callVolume=audio.getStreamVolume(AudioManager.STREAM_VOICE_CALL);
        assertHome(true);assertVolume(75);screen("veylo-home-portrait");
        for(int value:new int[]{25,0,75}){setHomeVolume(value);assertVolume(value);}
        assertSavedControls();record("VEYLO_CONTROLS_PASS: Saved Hindi/volume75 were retained; native slider actions25→0→75 preserved voice/mute preferences and system media/call volumes.");

        clickDescription("home","Settings");awaitRoot("settings");requirePresent("settings","Restore sound");screen("veylo-settings");
        clickButton("settings","Demo tools");awaitRoot("tools");
        onMain(()->{String text=visibleText(requireRoot("tools"));require(text.contains(DIAGNOSTIC),"Diagnostic details were not reachable in Demo tools");return null;});
        clickDescription("tools","Back");awaitRoot("settings");clickDescription("settings","Back");awaitHome(false);assertHome(false);
        record("VEYLO_NAVIGATION_PASS: Settings, Restore sound, Demo tools, technical details and Back→home are reachable.");

        clickButton("home","Start translating");awaitRoot("code");
        onMain(()->{
            EditText input=(EditText)description(requireRoot("code"),"Demo access code");require(!input.isSaveEnabled()&&!input.isSaveFromParentEnabled(),"Code field participates in view-state saving");require(input.getImportantForAutofill()==View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS,"Code field did not opt out of autofill");input.setText(CODE_FIXTURE);
            Bundle saved=new Bundle();Method save=initial.getClass().getDeclaredMethod("onSaveInstanceState",Bundle.class);save.setAccessible(true);save.invoke(initial,saved);
            Parcel parcel=Parcel.obtain();try{parcel.writeBundle(saved);byte[] bytes=parcel.marshall();require(!contains(bytes,CODE_FIXTURE.getBytes(StandardCharsets.UTF_8))&&!contains(bytes,CODE_FIXTURE.getBytes(StandardCharsets.UTF_16LE)),"Typed code leaked into saved Activity state");}finally{parcel.recycle();}return null;
        });
        assertNoStoredCode();clickButton("code","Cancel");await("code dialog dismissed",4000,()->onMain(()->root("code")==null));
        require(!serviceActive(),"Cancelling demo access started a service");assertNoStoredCode();
        await("sample enabled after access cancellation",3000,()->onMain(()->{View home=root("home");Button sample=home==null?null:button(home,"Try a sample");return sample!=null&&sample.isEnabled();}));
        record("VEYLO_ACCESS_PASS: Start requested access; cancel kept service inactive; code input opted out of state/autofill, typed fixture absent from Activity snapshot and preferences. Full credential-lifetime guarantees still require source review.");

        // No Activity/decor handle from the original orientation is used after this point.
        automation.setRotation(UiAutomation.ROTATION_FREEZE_90);awaitHome(true);assertSavedControls();screen("veylo-home-landscape");
        automation.setRotation(UiAutomation.ROTATION_FREEZE_0);awaitHome(false);assertHome(false);
        record("VEYLO_STAGE: Starting the real prepared sample, without entering a code or starting live translation.");
        clickButton("home","Try a sample");await("prepared session active",5000,()->serviceActive());
        require("PREVIEW".equals(serviceString("getSessionAction")),"Try a sample started a non-preview session");
        record("VEYLO_STAGE: Preview is active; locating its floating opener and binding the existing service.");
        await("floating controller available",5000,()->onMain(()->anyDescription("Open Veylo controls")!=null));
        bindPreview();clickAnyDescription("Open Veylo controls");awaitRoot("controller");
        record("VEYLO_STAGE: Checking the floating Voice, volume, Subtitles, Stop and initially collapsed secondary controls.");
        onMain(()->{
            View controls=requireRoot("controller");require(description(controls,"Voice") instanceof Switch,"Voice control missing");require(description(controls,"Voice volume") instanceof SeekBar,"Voice volume missing");require(description(controls,"Subtitles") instanceof Switch,"Subtitles control missing");require(button(controls,"Stop translating")!=null,"Stop control missing");require(description(controls,"Show subtitle style settings")==null&&description(controls,"Show English and capture details")==null,"Secondary controls appeared before opening Settings");return null;
        });
        record("VEYLO_STAGE: Switching subtitles off, closing controls and checking the separate sample identity.");
        clickDescription("controller","Subtitles");
        onMain(()->{require(!((Switch)description(requireRoot("controller"),"Subtitles")).isChecked(),"Subtitles did not switch off");return null;});
        clickDescription("controller","Close Veylo controls");
        await("sample identity with subtitles hidden",3000,()->onMain(()->sampleIdentityOutsideHome()));
        clickAnyDescription("Open Veylo controls");awaitRoot("controller");
        record("VEYLO_STAGE: Opening floating Settings, then Subtitle style and Details.");
        clickDescription("controller","Show translation settings");
        onMain(()->{View controls=requireRoot("controller");require(description(controls,"Show subtitle style settings")!=null&&description(controls,"Show English and capture details")!=null,"Secondary style/details controls missing under Settings");return null;});
        clickDescription("controller","Show subtitle style settings");
        onMain(()->{require(description(requireRoot("controller"),"Caption text size") instanceof SeekBar,"Subtitle appearance controls did not open");return null;});
        clickDescription("controller","Show English and capture details");
        onMain(()->{require(visibleText(requireRoot("controller")).contains("Original English"),"English/details did not open");return null;});
        record("VEYLO_OVERLAY_PASS: Voice, voice volume, subtitles and Stop are present; sample identity remains with subtitles off; appearance/details open under Settings.");
        record("VEYLO_STAGE: Clicking actual floating Stop while the LocalBinder binding remains held.");
        require(boundService!=null&&bindingOwned,"Stop regression has no live binding");
        clickButton("controller","Stop translating");
        await("Stop retires bound session",4000,()->!serviceActive());
        require(boundService!=null&&bindingOwned,"Binding was lost before checking stopped session");
        record("VEYLO_BOUND_STOP_PASS: Actual floating Stop set isSessionActive=false while the inspection binding was still held.");
        record("VEYLO_STAGE: Unbinding and checking the returned home and saved control values.");
        unbind();awaitHome(false);assertSavedControls();assertVolume(75);assertNoStoredCode();
    }
    private <T>T onMain(UiCall<T> call) throws Exception{
        AtomicReference<T> result=new AtomicReference<>();AtomicReference<Throwable> error=new AtomicReference<>();
        runOnMainSync(()->{try{result.set(call.run());}catch(Throwable failure){error.set(failure);}});
        if(error.get()!=null)throw new AssertionError("Native UI operation failed: "+causeChain(error.get()),error.get());return result.get();
    }
    private void await(String label,long timeout,Condition condition) throws Exception{
        long end=Math.min(deadline,SystemClock.elapsedRealtime()+timeout);
        do{if(condition.check())return;if(SystemClock.elapsedRealtime()>=end)break;SystemClock.sleep(100);}while(true);
        throw new AssertionError("Timed out: "+label+". UI: "+onMain(()->allText()));
    }
    private void awaitRoot(String scope) throws Exception{await(scope+" hierarchy",5000,()->onMain(()->{
        if(root(scope)!=null)return true;
        if("controller".equals(scope)){View opener=anyDescription("Open Veylo controls");if(opener!=null&&opener.isEnabled()){require(opener.performClick(),"Could not reopen the auto-closed controller");record("VEYLO_CONTROLLER_REOPEN: Reopened controls through their actual floating button while awaiting the hierarchy.");}}
        return false;
    }));}
    private void awaitHome(boolean landscape) throws Exception{
        await("fresh "+(landscape?"landscape":"portrait")+" home",6000,()->onMain(()->{View home=root("home");return home!=null&&home.getWidth()>0&&home.getHeight()>0&&(landscape?home.getWidth()>home.getHeight():home.getHeight()>home.getWidth());}));
    }
    private View root(String scope){
        for(View candidate:WindowInspector.getGlobalWindowViews()){
            if(!candidate.isAttachedToWindow()||!candidate.isShown())continue;
            if("home".equals(scope)&&button(candidate,"Try a sample")!=null)return candidate;
            if("settings".equals(scope)&&button(candidate,"Restore sound")!=null)return candidate;
            if("tools".equals(scope)&&button(candidate,"Play prepared sample")!=null)return candidate;
            if("code".equals(scope)&&description(candidate,"Demo access code") instanceof EditText)return candidate;
            if("controller".equals(scope)&&description(candidate,"Close Veylo controls")!=null)return candidate;
        }return null;
    }
    private View requireRoot(String scope){
        View view=root(scope);
        if(view==null&&"controller".equals(scope)){
            View opener=anyDescription("Open Veylo controls");
            if(opener!=null&&opener.isEnabled()){require(opener.performClick(),"Could not reopen the auto-closed controller");record("VEYLO_CONTROLLER_REOPEN: Reopened controls through their actual floating button before the next guarded assertion/action.");view=root(scope);}
        }
        require(view!=null,"Missing current "+scope+" hierarchy");return view;
    }
    private void assertHome(boolean fit) throws Exception{
        onMain(()->{
            View home=requireRoot("home");String value=visibleText(home);require(value.contains("Veylo"),"Veylo home title missing");Button start=button(home,"Start translating");require(start!=null&&button(home,"Try a sample")!=null,"Home primary/sample actions missing");
            String lower=value.toLowerCase(Locale.ROOT);for(String forbidden:new String[]{"pcm","legacy","gemini","fish audio","testing build","diagnostic"})require(!lower.contains(forbidden),"Home leaked technical content: "+forbidden);
            if(fit){Rect shown=new Rect(),frame=new Rect();start.getWindowVisibleDisplayFrame(frame);int[] at=new int[2];start.getLocationOnScreen(at);require(start.getGlobalVisibleRect(shown)&&shown.width()==start.getWidth()&&shown.height()==start.getHeight()&&at[1]>=frame.top&&at[1]+start.getHeight()<=frame.bottom,"Start translating is not fully visible at normal portrait size");record("VEYLO_HOME_FIT: Start "+shown+"; available "+frame+"; density="+getTargetContext().getResources().getDisplayMetrics().density);}
            return null;
        });assertSavedControls();
    }
    private void assertSavedControls() throws Exception{
        require("hi".equals(preferences.getString("language","")),"Saved Hindi was overwritten");require(!preferences.getBoolean("voice",true)&&preferences.getBoolean("isolateOriginal",false),"Voice/original-sound preferences changed");
        onMain(()->{View home=requireRoot("home");View chooser=description(home,"Translation language");require(chooser instanceof Spinner,"Home language selector missing");require(((Spinner)chooser).getSelectedItem().toString().contains("Hindi"),"Home did not select saved Hindi");return null;});
    }
    private void setHomeVolume(int value) throws Exception{
        onMain(()->{View view=description(requireRoot("home"),"Translation volume");require(view instanceof SeekBar,"Home volume slider missing");Bundle args=new Bundle();args.putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE,value);require(view.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId(),args),"Native slider action rejected "+value);return null;});
    }
    private void assertVolume(int value) throws Exception{
        require(preferences.getInt("speechVolumePercent",-1)==value,"Volume preference is not "+value);require(audio.getStreamVolume(AudioManager.STREAM_MUSIC)==mediaVolume&&audio.getStreamVolume(AudioManager.STREAM_VOICE_CALL)==callVolume,"Voice slider changed a system stream volume");
        onMain(()->{View slider=description(requireRoot("home"),"Translation volume");require(slider instanceof SeekBar&&((SeekBar)slider).getProgress()==value,"Home slider is not "+value);return null;});
    }
    private void assertNoStoredCode(){for(Map.Entry<String,?> entry:preferences.getAll().entrySet()){String key=entry.getKey().toLowerCase(Locale.ROOT);require(!(key.contains("demo")&&key.contains("code")),"Demo code preference exists");require(!CODE_FIXTURE.equals(entry.getValue()),"Typed fixture persisted in preferences");}}
    private void requirePresent(String scope,String label) throws Exception{onMain(()->{require(button(requireRoot(scope),label)!=null,"Missing "+label);return null;});}
    private void clickButton(String scope,String label) throws Exception{
        onMain(()->{Button target=button(requireRoot(scope),label);require(target!=null&&target.isEnabled(),"Button unavailable: "+label);target.requestRectangleOnScreen(new Rect(0,0,target.getWidth(),target.getHeight()),true);require(target.performClick(),"Button click failed: "+label);return null;});
    }
    private void clickDescription(String scope,String label) throws Exception{onMain(()->{View target=description(requireRoot(scope),label);require(target!=null&&target.isEnabled(),"Control unavailable: "+label);target.requestRectangleOnScreen(new Rect(0,0,target.getWidth(),target.getHeight()),true);boolean before=target instanceof Switch&&((Switch)target).isChecked();boolean clicked=target.performClick();if(target instanceof Switch)require(((Switch)target).isChecked()!=before,"Switch did not change: "+label);else require(clicked,"Control click failed: "+label);return null;});}
    private void clickAnyDescription(String label) throws Exception{onMain(()->{View target=anyDescription(label);require(target!=null&&target.isEnabled(),"Floating control unavailable: "+label);require(target.performClick(),"Floating control click failed: "+label);return null;});}
    private View anyDescription(String label){for(View candidate:WindowInspector.getGlobalWindowViews()){if(!candidate.isAttachedToWindow())continue;View found=description(candidate,label);if(found!=null)return found;}return null;}
    private boolean sampleIdentityOutsideHome(){for(View candidate:WindowInspector.getGlobalWindowViews())if(candidate.isAttachedToWindow()&&candidate.isShown()&&button(candidate,"Try a sample")==null&&hasExactVisibleText(candidate,"Sample · not live"))return true;return false;}
    private static Button button(View view,String label){if(!view.isShown())return null;if(view instanceof Button&&label.contentEquals(((Button)view).getText()))return(Button)view;if(view instanceof ViewGroup){ViewGroup parent=(ViewGroup)view;for(int i=0;i<parent.getChildCount();i++){Button found=button(parent.getChildAt(i),label);if(found!=null)return found;}}return null;}
    private static View description(View view,String label){if(!view.isShown())return null;if(label.contentEquals(view.getContentDescription()==null?"":view.getContentDescription()))return view;if(view instanceof ViewGroup){ViewGroup parent=(ViewGroup)view;for(int i=0;i<parent.getChildCount();i++){View found=description(parent.getChildAt(i),label);if(found!=null)return found;}}return null;}
    private static String visibleText(View view){if(!view.isShown())return"";StringBuilder text=new StringBuilder();if(view instanceof TextView)text.append(((TextView)view).getText()).append(" | ");if(view instanceof ViewGroup){ViewGroup parent=(ViewGroup)view;for(int i=0;i<parent.getChildCount();i++)text.append(visibleText(parent.getChildAt(i)));}return text.toString();}
    private static boolean hasExactVisibleText(View view,String label){if(!view.isShown())return false;if(view instanceof TextView&&label.contentEquals(((TextView)view).getText())){Rect bounds=new Rect();if(view.getGlobalVisibleRect(bounds)&&!bounds.isEmpty())return true;}if(view instanceof ViewGroup){ViewGroup parent=(ViewGroup)view;for(int i=0;i<parent.getChildCount();i++)if(hasExactVisibleText(parent.getChildAt(i),label))return true;}return false;}
    private String allText(){StringBuilder text=new StringBuilder();for(View root:WindowInspector.getGlobalWindowViews())if(root.isAttachedToWindow())text.append(visibleText(root));return text.toString();}
    private boolean serviceActive() throws Exception{return(Boolean)getTargetContext().getClassLoader().loadClass(PACKAGE+".CaptionService").getMethod("isSessionActive").invoke(null);}
    private String serviceString(String method) throws Exception{return(String)getTargetContext().getClassLoader().loadClass(PACKAGE+".CaptionService").getMethod(method).invoke(null);}
    private void bindPreview() throws Exception{
        connection=new ServiceConnection(){public void onServiceConnected(ComponentName name,IBinder binder){try{boundService=binder.getClass().getMethod("service").invoke(binder);}catch(Throwable error){bindingError=error;}}public void onServiceDisconnected(ComponentName name){boundService=null;}};
        onMain(()->{bindingOwned=getTargetContext().bindService(new Intent().setClassName(PACKAGE,PACKAGE+".CaptionService"),connection,0);require(bindingOwned,"Could not bind the existing preview service");return null;});
        await("public LocalBinder connected",4000,()->{if(bindingError!=null)throw new AssertionError("LocalBinder failed",bindingError);return boundService!=null;});
    }
    private void unbind() throws Exception{if(bindingOwned){onMain(()->{getTargetContext().unbindService(connection);return null;});bindingOwned=false;boundService=null;connection=null;}}
    private void screen(String name) throws Exception{
        SystemClock.sleep(200);Bitmap image=automation.takeScreenshot();require(image!=null,"Actual screen capture unavailable: "+name);
        File target=new File(getTargetContext().getFilesDir(),name+".png");try(FileOutputStream output=new FileOutputStream(target)){require(image.compress(Bitmap.CompressFormat.PNG,100,output),"Screen PNG encoding failed");}finally{image.recycle();}record("VEYLO_SCREENSHOT: SCREEN_CAPTURE "+target.getAbsolutePath());
    }
    private static boolean contains(byte[] source,byte[] expected){outer:for(int i=0;i<=source.length-expected.length;i++){for(int j=0;j<expected.length;j++)if(source[i+j]!=expected[j])continue outer;return true;}return false;}
    private static String causeChain(Throwable error){StringBuilder result=new StringBuilder();Throwable current=error;for(int i=0;current!=null&&i<8;i++){if(i>0)result.append(" <- ");result.append(current.toString());Throwable next=current.getCause();if(next==current)break;current=next;}return result.toString();}
    private static String failure(Throwable error){StringWriter text=new StringWriter();error.printStackTrace(new PrintWriter(text));return causeChain(error)+"\n"+text.toString();}
    private static void require(boolean condition,String message){if(!condition)throw new AssertionError(message);}
    private void record(String message){evidence.append(message).append('\n');android.util.Log.i("VeyloUiSmoke",message);Bundle progress=new Bundle();progress.putString("stream",message+"\n");sendStatus(0,progress);}
}
