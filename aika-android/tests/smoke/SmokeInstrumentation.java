package dev.aika.match.smoke;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Intent;
import android.content.ComponentName;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.view.View;
import android.view.ViewGroup;
import android.view.inspector.WindowInspector;
import java.util.concurrent.atomic.AtomicReference;
import android.widget.Button;
import android.widget.SeekBar;
import android.widget.Switch;
import java.io.File;
import java.io.FileOutputStream;

/** Runs solely inside the disposable emulator selected by emulator-smoke.mjs. */
public final class SmokeInstrumentation extends Instrumentation {
    private final StringBuilder evidence = new StringBuilder();
    private boolean volumeOnly;
    private ServiceConnection volumeConnection;
    private volatile Object volumeService;
    private volatile Throwable volumeBindingError;
    @Override public void onCreate(Bundle arguments) { super.onCreate(arguments); volumeOnly=arguments!=null&&"true".equals(arguments.getString("volumeOnly")); start(); }
    @Override public void onStart() {
        Bundle result = new Bundle();
        try {
            UiAutomation automation = getUiAutomation();
            AccessibilityServiceInfo info = automation.getServiceInfo();
            info.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS | AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            automation.setServiceInfo(info);
            record("AIKA_STAGE: Launching MainActivity.");
            Intent launch = new Intent().setClassName("dev.aika.match", "dev.aika.match.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if(volumeOnly){
                volumeSmoke(launch);
                result.putString("stream",evidence.toString());finish(Activity.RESULT_OK,result);return;
            }
            final Activity activity = startActivitySync(launch);
            if (activity == null) throw new AssertionError("MainActivity did not launch");
            record("AIKA_STAGE: MainActivity launched; starting prepared overlay.");
            runOnMainSync(() -> {
                Button prepared = button(activity.getWindow().getDecorView(), "Start prepared overlay");
                if (prepared == null) throw new AssertionError("Prepared overlay control missing");
                prepared.performClick();
            });
            awaitView("Open Aika controls");
            if (!serviceRunning()) throw new AssertionError("Prepared overlay service did not stay running");
            screenshot("captions-minimal");
            clickView("Open Aika controls");awaitView("Close Aika controls");
            awaitView("Show translated captions");awaitView("Play translated audio");
            screenshot("controller-open");
            clickView("Show English and capture details");awaitView("Hide English and capture details");
            clickView("Close Aika controls");awaitView("Open Aika controls");
            getUiAutomation().setRotation(UiAutomation.ROTATION_FREEZE_90);SystemClock.sleep(700);
            screenshot("captions-landscape");
            clickView("Open Aika controls");awaitView("Close Aika controls");
            record("AIKA_OVERLAY_PASS: Closed subtitles/controller, open/close, details and landscape rendering stayed active.");
            clickView("Stop Aika");awaitStopped();
            getUiAutomation().setRotation(UiAutomation.ROTATION_UNFREEZE);
            record("AIKA_SMOKE_PASS: MainActivity launched; prepared overlay stayed active; overlay Stop ended service.");
            runOnMainSync(()->getTargetContext().startActivity(launch));
            try {
                AudioManager audio = (AudioManager) getTargetContext().getSystemService(android.content.Context.AUDIO_SERVICE);
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) * 3 / 4), 0);
                getTargetContext().getSharedPreferences("aika-status", 0).edit().remove("lastStatus").commit();
                record("AIKA_STAGE: Starting provider-free audio capture self-test.");
                runOnMainSync(() -> {
                    Button test = null;for(View root:WindowInspector.getGlobalWindowViews()){test=button(root,"Test audio capture");if(test!=null)break;}
                    if (test == null) throw new AssertionError("Audio self-test control missing");
                    test.performClick();
                });
                approveProjection();
                String captureStatus = "";
                long deadline = SystemClock.elapsedRealtime() + 18000;
                while (SystemClock.elapsedRealtime() < deadline) {
                    captureStatus = getTargetContext().getSharedPreferences("aika-status", 0).getString("lastStatus", "");
                    if (captureStatus.contains("captured its sample") || captureStatus.contains("could not capture its own")) break;
                    SystemClock.sleep(500);
                }
                screenshot("island-capture-self-test");
                String visible = allWindowsText();
                record("AIKA_CAPTURE_STATUS: " + captureStatus);
                record("AIKA_CAPTURE_UI: " + visible);
                if (!captureStatus.contains("captured its sample")) throw new AssertionError("Self-test did not report usable captured audio: " + captureStatus);
                record("AIKA_CAPTURE_PASS: Full-display consent accepted; own permitted sample captured.");
            } catch (Throwable captureError) {
                record("AIKA_CAPTURE_FAIL: " + captureError.toString());
            } finally {
                runOnMainSync(() -> getTargetContext().stopService(new Intent().setClassName("dev.aika.match", "dev.aika.match.CaptionService")));
                awaitStopped();
            }
            result.putString("stream", evidence.toString());
            finish(Activity.RESULT_OK, result);
        } catch (Throwable error) {
            record("AIKA_SMOKE_FAIL: " + error.toString());
            try { screenshot("island-failure"); } catch (Throwable ignored) {}
            result.putString("stream", evidence.toString());
            finish(Activity.RESULT_CANCELED, result);
        }
    }
    private void volumeSmoke(Intent launch) throws Exception {
        SharedPreferences preferences=getTargetContext().getSharedPreferences("aika-preferences",0);
        // Fixture state belongs solely to the disposable test AVD. No live session/provider is started.
        if(!preferences.edit().remove("speechVolumePercent").putBoolean("voice",false).putBoolean("isolateOriginal",true).commit())throw new AssertionError("Volume fixture preferences were not saved");
        getUiAutomation().setRotation(UiAutomation.ROTATION_FREEZE_0);
        final Activity activity=startActivitySync(launch);
        if(activity==null)throw new AssertionError("MainActivity did not launch");
        AudioManager audio=(AudioManager)getTargetContext().getSystemService(android.content.Context.AUDIO_SERVICE);
        final int mediaVolume=audio.getStreamVolume(AudioManager.STREAM_MUSIC),callVolume=audio.getStreamVolume(AudioManager.STREAM_VOICE_CALL);
        AtomicReference<SeekBar> setupControl=new AtomicReference<>();
        runOnMainSync(()->{View view=findView(activity.getWindow().getDecorView(),"Translation volume");if(!(view instanceof SeekBar))throw new AssertionError("Setup translation-volume slider missing");setupControl.set((SeekBar)view);});
        assertVolume(setupControl.get(),100,preferences,audio,mediaVolume,callVolume,false);
        record("AIKA_VOLUME_STAGE: Setup default is 100%; testing 25, 0, 75 with native accessibility progress actions.");
        for(int percent:new int[]{25,0,75}){setVolume(setupControl.get(),percent);assertVolume(setupControl.get(),percent,preferences,audio,mediaVolume,callVolume,false);}
        showVolume(setupControl.get());screenshot("volume-setup");
        runOnMainSync(()->{Button prepared=button(activity.getWindow().getDecorView(),"Start prepared overlay");if(prepared==null)throw new AssertionError("Prepared overlay control missing");prepared.performClick();});
        awaitView("Open Aika controls");if(!serviceRunning())throw new AssertionError("Prepared overlay service did not stay running");
        try {
            bindVolumeService();
            clickView("Open Aika controls");awaitView("Close Aika controls");
            SeekBar overlayControl=awaitOverlayVolume();
            assertVolume(overlayControl,75,preferences,audio,mediaVolume,callVolume,true);
            record("AIKA_VOLUME_STAGE: Floating slider retained 75%; testing 100, 25, 0, 75 without changing voice/isolation/system volume.");
            for(int percent:new int[]{100,25,0,75}){setVolume(overlayControl,percent);assertVolume(overlayControl,percent,preferences,audio,mediaVolume,callVolume,true);}
            clickView("Close Aika controls");awaitView("Open Aika controls");
            clickView("Open Aika controls");awaitView("Close Aika controls");overlayControl=awaitOverlayVolume();assertVolume(overlayControl,75,preferences,audio,mediaVolume,callVolume,true);
            reopenControls();overlayControl=awaitOverlayVolume();showVolume(overlayControl);overlayViewScreenshot("volume-controller-portrait");
            getUiAutomation().setRotation(UiAutomation.ROTATION_FREEZE_90);SystemClock.sleep(700);
            reopenControls();overlayControl=awaitOverlayVolume();assertVolume(overlayControl,75,preferences,audio,mediaVolume,callVolume,true);showVolume(overlayControl);overlayViewScreenshot("volume-controller-landscape");
            record("AIKA_VOLUME_PASS: Actual setup/floating sliders persisted 100→25→0→75; active service gain field followed 0/75; voice/isolation preferences and system media/call volumes stayed unchanged; controller close/reopen and rotation retained 75%.");
            record("AIKA_OVERLAY_PASS: Volume controller open/close and portrait/landscape rendering stayed active.");
            ServiceConnection connection=volumeConnection;runOnMainSync(()->getTargetContext().unbindService(connection));volumeConnection=null;volumeService=null;
            reopenControls();clickView("Stop Aika");awaitStopped();record("AIKA_STOP_PASS: Floating Stop ended the prepared service.");
        } finally {
            if(volumeConnection!=null){ServiceConnection connection=volumeConnection;runOnMainSync(()->getTargetContext().unbindService(connection));volumeConnection=null;volumeService=null;}
            runOnMainSync(()->getTargetContext().stopService(new Intent().setClassName("dev.aika.match","dev.aika.match.CaptionService")));
            awaitStopped();getUiAutomation().setRotation(UiAutomation.ROTATION_UNFREEZE);
        }
        startActivitySync(new Intent(launch).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK));
        View reopenedControl=awaitView("Translation volume");
        if(!(reopenedControl instanceof SeekBar))throw new AssertionError("Reopened setup slider missing");
        assertVolume((SeekBar)reopenedControl,75,preferences,audio,mediaVolume,callVolume,false);
        record("AIKA_SMOKE_PASS: MainActivity and prepared overlay ran without provider calls; Stop ended service; reopening setup retained 75%.");
    }
    private void setVolume(SeekBar bar,int percent){
        runOnMainSync(()->{Bundle args=new Bundle();args.putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE,percent);if(!bar.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId(),args))throw new AssertionError("Slider rejected native accessibility progress "+percent);});
    }
    private void showVolume(SeekBar bar){runOnMainSync(()->bar.requestRectangleOnScreen(new Rect(0,0,bar.getWidth(),bar.getHeight()),true));}
    private void reopenControls(){
        AtomicReference<View> close=new AtomicReference<>();
        runOnMainSync(()->{for(View root:WindowInspector.getGlobalWindowViews()){View view=findView(root,"Close Aika controls");if(view!=null){close.set(view);break;}}if(close.get()!=null)close.get().performClick();});
        awaitView("Open Aika controls");clickView("Open Aika controls");awaitView("Close Aika controls");
    }
    /** This image is the real native controller View drawn to a bitmap, not proof of display composition. */
    private void overlayViewScreenshot(String name)throws Exception{
        AtomicReference<Bitmap> rendered=new AtomicReference<>();
        runOnMainSync(()->{for(View root:WindowInspector.getGlobalWindowViews())if(findView(root,"Close Aika controls")!=null){if(root.getWidth()<=0||root.getHeight()<=0)throw new AssertionError("Controller has no measured bounds");Bitmap bitmap=Bitmap.createBitmap(root.getWidth(),root.getHeight(),Bitmap.Config.ARGB_8888);root.draw(new android.graphics.Canvas(bitmap));rendered.set(bitmap);break;}});
        Bitmap bitmap=rendered.get();if(bitmap==null)throw new AssertionError("Native controller unavailable for view render");
        File target=new File(getTargetContext().getExternalFilesDir(null),name+".png");
        try(FileOutputStream output=new FileOutputStream(target)){if(!bitmap.compress(Bitmap.CompressFormat.PNG,100,output))throw new AssertionError("View render encode failed");}finally{bitmap.recycle();}
        record("AIKA_VIEW_RENDER: "+name+" "+target.getAbsolutePath()+" (native View only; screen composition unverified)");
    }
    private void assertVolume(SeekBar bar,int expected,SharedPreferences preferences,AudioManager audio,int mediaVolume,int callVolume,boolean withService) throws Exception {
        AtomicReference<Throwable> error=new AtomicReference<>();
        runOnMainSync(()->{try{if(bar.getProgress()!=expected)throw new AssertionError("Slider progress "+bar.getProgress()+" != "+expected);if(withService){View voice=awaitOverlayRootView("Play translated audio");if(!(voice instanceof Switch)||((Switch)voice).isChecked())throw new AssertionError("Volume changed the translated-audio switch");}}catch(Throwable failure){error.set(failure);}});
        if(error.get()!=null)throw new AssertionError(error.get());
        if(preferences.getInt("speechVolumePercent",100)!=expected)throw new AssertionError("Saved volume did not become "+expected);
        if(preferences.getBoolean("voice",true)||!preferences.getBoolean("isolateOriginal",false))throw new AssertionError("Volume changed voice or original-isolation preference");
        if(audio.getStreamVolume(AudioManager.STREAM_MUSIC)!=mediaVolume||audio.getStreamVolume(AudioManager.STREAM_VOICE_CALL)!=callVolume)throw new AssertionError("Translation slider changed system stream volume");
        if(withService){java.lang.reflect.Field field=volumeService.getClass().getDeclaredField("speechVolumePercent");field.setAccessible(true);if(field.getInt(volumeService)!=expected)throw new AssertionError("Active service volume did not become "+expected);}
    }
    private View awaitOverlayRootView(String description){
        for(View root:WindowInspector.getGlobalWindowViews())if(findView(root,"Close Aika controls")!=null){View found=findView(root,description);if(found!=null)return found;}
        throw new AssertionError("Floating control missing: "+description);
    }
    private SeekBar awaitOverlayVolume(){
        long deadline=SystemClock.elapsedRealtime()+7000;AtomicReference<SeekBar> found=new AtomicReference<>();
        while(SystemClock.elapsedRealtime()<deadline){runOnMainSync(()->{for(View root:WindowInspector.getGlobalWindowViews())if(findView(root,"Close Aika controls")!=null){View view=findView(root,"Translation volume");if(view instanceof SeekBar){found.set((SeekBar)view);break;}}});if(found.get()!=null)return found.get();SystemClock.sleep(150);}
        throw new AssertionError("Floating translation-volume slider missing");
    }
    private void bindVolumeService(){
        volumeConnection=new ServiceConnection(){
            public void onServiceConnected(ComponentName name,IBinder binder){try{volumeService=binder.getClass().getMethod("service").invoke(binder);}catch(Throwable error){volumeBindingError=error;}}
            public void onServiceDisconnected(ComponentName name){volumeService=null;}
        };
        runOnMainSync(()->{if(!getTargetContext().bindService(new Intent().setClassName("dev.aika.match","dev.aika.match.CaptionService"),volumeConnection,0))throw new AssertionError("Could not bind running caption service");});
        long deadline=SystemClock.elapsedRealtime()+5000;while(volumeService==null&&volumeBindingError==null&&SystemClock.elapsedRealtime()<deadline)SystemClock.sleep(100);
        if(volumeService==null)throw new AssertionError("Caption service binder unavailable: "+volumeBindingError);
    }
    private void record(String value) {
        evidence.append(value).append('\n');
        android.util.Log.i("AikaSmoke", value);
        Bundle progress = new Bundle();progress.putString("stream", value + "\n");sendStatus(0, progress);
    }
    private void screenshot(String name) throws Exception {
        SystemClock.sleep(300); // Let the caption layout/scale transition reach its rendered state.
        Bitmap bitmap = getUiAutomation().takeScreenshot();
        if (bitmap == null) throw new AssertionError("Screenshot unavailable: " + name);
        File directory = getTargetContext().getExternalFilesDir(null);
        if (directory == null) throw new AssertionError("Screenshot directory unavailable");
        File target = new File(directory, name + ".png");
        try (FileOutputStream output = new FileOutputStream(target)) {
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) throw new AssertionError("Screenshot encode failed");
        } finally { bitmap.recycle(); }
        record("AIKA_SCREENSHOT: " + name + " " + target.getAbsolutePath());
    }
    private void clickView(String description){
        final View view=awaitView(description);runOnMainSync(()->{if(!view.performClick())throw new AssertionError("Could not click "+description);});
    }
    private View awaitView(String description){
        long deadline=SystemClock.elapsedRealtime()+10000;
        while(SystemClock.elapsedRealtime()<deadline){
            dismissLauncherAnr();AtomicReference<View> result=new AtomicReference<>();
            runOnMainSync(()->{for(View root:WindowInspector.getGlobalWindowViews()){View found=findView(root,description);if(found!=null){result.set(found);break;}}});
            if(result.get()!=null)return result.get();SystemClock.sleep(200);
        }
        throw new AssertionError("Native overlay view unavailable: "+description);
    }
    private static View findView(View view,String description){
        if(description.contentEquals(view.getContentDescription()==null?"":view.getContentDescription())&&view.isShown()&&view.isEnabled())return view;
        if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++){View found=findView(group.getChildAt(i),description);if(found!=null)return found;}}
        return null;
    }
    private void clickDescription(String description) {
        AccessibilityNodeInfo target = awaitDescription(description);
        if (!target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) throw new AssertionError("Could not click " + description);
    }
    private AccessibilityNodeInfo awaitDescription(String description) {
        long deadline = SystemClock.elapsedRealtime() + 7000;
        while (SystemClock.elapsedRealtime() < deadline) {
            dismissLauncherAnr();
            for (AccessibilityWindowInfo window : getUiAutomation().getWindows()) {
                AccessibilityNodeInfo found = descriptionNode(window.getRoot(), description);
                if (found != null) return found;
            }
            AccessibilityNodeInfo found = descriptionNode(getUiAutomation().getRootInActiveWindow(), description);
            if (found != null) return found;
            SystemClock.sleep(250);
        }
        throw new AssertionError("Overlay control unavailable: " + description + ". UI: " + allWindowsText());
    }
    private void dismissLauncherAnr() {
        // This disposable Play Store image may show a launcher bootstrap ANR.
        // Never dismiss a target-app ANR or substitute a click for an island assertion.
        String observed = allWindowsText();
        if (!observed.contains("Pixel Launcher isn't responding")) return;
        for (AccessibilityWindowInfo window : getUiAutomation().getWindows()) {
            AccessibilityNodeInfo close = textNode(window.getRoot(), "Close app");
            while (close != null && !close.isClickable()) close = close.getParent();
            if (close != null && close.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                record("AIKA_ENVIRONMENT: Dismissed the disposable emulator's Pixel Launcher ANR.");
                SystemClock.sleep(300);return;
            }
        }
    }
    private static AccessibilityNodeInfo textNode(AccessibilityNodeInfo node, String value) {
        if (node == null) return null;
        if (value.contentEquals(node.getText() == null ? "" : node.getText())) return node;
        for (int index = 0; index < node.getChildCount(); index++) {
            AccessibilityNodeInfo found = textNode(node.getChild(index), value);
            if (found != null) return found;
        }
        return null;
    }
    private static AccessibilityNodeInfo descriptionNode(AccessibilityNodeInfo node, String description) {
        if (node == null) return null;
        if (description.contentEquals(node.getContentDescription() == null ? "" : node.getContentDescription())
                && node.isVisibleToUser() && node.isClickable() && node.isEnabled()) return node;
        for (int index = 0; index < node.getChildCount(); index++) {
            AccessibilityNodeInfo found = descriptionNode(node.getChild(index), description);
            if (found != null) return found;
        }
        return null;
    }
    private String allWindowsText() {
        StringBuilder text = new StringBuilder();
        for (AccessibilityWindowInfo window : getUiAutomation().getWindows()) text.append(describe(window.getRoot()));
        if (text.length() == 0) text.append(describe(getUiAutomation().getRootInActiveWindow()));
        return text.toString();
    }
    private void awaitStopped() {
        long deadline = SystemClock.elapsedRealtime() + 4000;
        while (serviceRunning() && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(200);
        if (serviceRunning()) throw new AssertionError("Stop did not end the overlay service");
    }
    private void approveProjection() {
        UiAutomation automation = getUiAutomation();
        AccessibilityServiceInfo info = automation.getServiceInfo();
        info.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
        automation.setServiceInfo(info);
        long deadline = SystemClock.elapsedRealtime() + 10000;
        String observed = "";
        while (SystemClock.elapsedRealtime() < deadline) {
            dismissLauncherAnr();
            AccessibilityNodeInfo root = automation.getRootInActiveWindow();
            observed = allWindowsText();
            AccessibilityNodeInfo confirm = projectionButton(root);
            if (confirm == null) for (AccessibilityWindowInfo window : automation.getWindows()) {
                confirm = projectionButton(window.getRoot());if (confirm != null) break;
            }
            if (confirm != null && confirm.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
            SystemClock.sleep(400);
        }
        throw new AssertionError("Projection consent button not available. Observed UI: " + observed);
    }
    private static AccessibilityNodeInfo projectionButton(AccessibilityNodeInfo node) {
        if (node == null) return null;
        String text = node.getText() == null ? "" : node.getText().toString().toLowerCase(java.util.Locale.US);
        String pkg = node.getPackageName() == null ? "" : node.getPackageName().toString();
        if (pkg.equals("com.android.systemui") && node.isClickable() && node.isEnabled()
                && (text.equals("start now") || text.equals("start recording") || text.equals("share screen") || text.equals("share"))) return node;
        for (int index = 0; index < node.getChildCount(); index++) {
            AccessibilityNodeInfo found = projectionButton(node.getChild(index));
            if (found != null) return found;
        }
        return null;
    }
    private static String describe(AccessibilityNodeInfo node) {
        if (node == null) return "";
        StringBuilder text = new StringBuilder();
        if (node.getText() != null) text.append(node.getText()).append(" | ");
        for (int index = 0; index < node.getChildCount(); index++) text.append(describe(node.getChild(index)));
        return text.toString();
    }
    private boolean serviceRunning() {
        ActivityManager manager = (ActivityManager) getTargetContext().getSystemService(android.content.Context.ACTIVITY_SERVICE);
        for (ActivityManager.RunningServiceInfo service : manager.getRunningServices(100))
            if (service.service.getClassName().equals("dev.aika.match.CaptionService")) return true;
        return false;
    }
    private static Button button(View view, String title) {
        if (view instanceof Button && title.contentEquals(((Button) view).getText())) return (Button) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                Button found = button(group.getChildAt(index), title);
                if (found != null) return found;
            }
        }
        return null;
    }
}
