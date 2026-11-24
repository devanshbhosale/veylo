package dev.aika.match;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import java.util.ArrayList;

/** A small listening home, with operator and diagnostic controls kept in Settings. */
public class MainActivity extends Activity {
    private static final int PERMISSIONS=11, SHARE_AUDIO=12;
    private static final String HOME="home", SETTINGS_PAGE="settings", TOOLS="tools", ABOUT="about", VIDEO="VIDEO";
    private final int background=Color.rgb(244,247,243),ink=Color.rgb(28,47,42),muted=Color.rgb(96,114,106),teal=Color.rgb(23,77,69),line=Color.rgb(218,229,221);
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ArrayList<Button> sessionButtons=new ArrayList<>();
    private SharedPreferences preferences;
    private String page=HOME,pendingAction,consentAction,demoCode="",localMessage="";
    private boolean resumed,callbacksMuted,waitingForOverlaySettings,requestingPermissions,resumePending,waitingForStop,codeIsReplacement;
    private AlertDialog dialog;
    private TextView status,speechVolumeLabel,activeHint,technicalDetails;
    private Spinner language;
    private SeekBar speechVolume;
    private Switch isolateOriginal;
    private Button primaryAction;
    private final Runnable poll=new Runnable(){public void run(){if(!resumed)return;refreshSessionUi();main.postDelayed(this,500);}};

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        preferences=getSharedPreferences("aika-preferences",0);
        if(!preferences.contains("migrated"))preferences.edit().putBoolean("voice",getPreferences(0).getBoolean("voice",false)).putString("language",getPreferences(0).getString("language","mr")).putBoolean("migrated",true).apply();
        OriginalAudioIsolation.recover(this);
        if(saved!=null){
            page=saved.getString("page",HOME);pendingAction=saved.getString("pendingAction");consentAction=saved.getString("consentAction");
            waitingForOverlaySettings=saved.getBoolean("waitingForOverlaySettings");requestingPermissions=saved.getBoolean("requestingPermissions");
            resumePending=pendingAction!=null&&!waitingForOverlaySettings&&!requestingPermissions&&consentAction==null;
        }
        getWindow().setStatusBarColor(background);getWindow().setNavigationBarColor(background);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        showPage(page);
        if(getIntent().getBooleanExtra("requestDemoAccess",false)){getIntent().removeExtra("requestDemoAccess");demoCode="";pendingAction=VIDEO;resumePending=true;}
    }
    private void showPage(String requested){
        if(SETTINGS_PAGE.equals(requested))showSettings();else if(TOOLS.equals(requested))showTools();else if(ABOUT.equals(requested))showAbout();else showHome();
    }
    private LinearLayout newPage(String name){
        page=name;status=null;speechVolumeLabel=null;activeHint=null;technicalDetails=null;language=null;speechVolume=null;isolateOriginal=null;primaryAction=null;sessionButtons.clear();
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);scroll.setBackgroundColor(background);
        LinearLayout content=column();content.setPadding(dp(24),dp(14),dp(24),dp(16));scroll.addView(content,new ScrollView.LayoutParams(-1,-2));setContentView(scroll);return content;
    }
    private void showHome(){
        LinearLayout content=newPage(HOME);
        LinearLayout header=row();TextView brand=text("Veylo",20,true,teal);header.addView(brand,new LinearLayout.LayoutParams(0,dp(48),1));
        Button settings=makeButton("⚙",false,v->showSettings());settings.setTextSize(22);settings.setContentDescription("Settings");header.addView(settings,new LinearLayout.LayoutParams(dp(48),dp(48)));content.addView(header);
        TextView title=text("Hear it in\nyour language.",27,true,ink);title.setLineSpacing(dp(1),1);add(content,title,10);
        LinearLayout options=column();options.setPadding(dp(18),dp(12),dp(18),dp(12));options.setBackground(shape(Color.WHITE,22,true));add(content,options,18);
        TextView languageLabel=text("Language",13,true,muted);options.addView(languageLabel);
        LinearLayout languageRow=row();languageRow.addView(text("English  →",16,false,ink),new LinearLayout.LayoutParams(dp(103),dp(52)));
        language=new Spinner(this,Spinner.MODE_DROPDOWN);language.setContentDescription("Translation language");
        ArrayAdapter<String> adapter=new ArrayAdapter<String>(this,android.R.layout.simple_spinner_item,DemoLanguages.NAMES){
            @Override public View getView(int position,View recycled,android.view.ViewGroup parent){TextView view=(TextView)super.getView(position,recycled,parent);view.setTextColor(ink);view.setTextSize(16);return view;}
            @Override public View getDropDownView(int position,View recycled,android.view.ViewGroup parent){TextView view=(TextView)super.getDropDownView(position,recycled,parent);view.setTextColor(ink);view.setTextSize(16);view.setMinHeight(dp(48));return view;}
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);language.setAdapter(adapter);language.setId(View.generateViewId());languageLabel.setLabelFor(language.getId());languageRow.addView(language,new LinearLayout.LayoutParams(0,dp(52),1));options.addView(languageRow);
        language.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onItemSelected(AdapterView<?> parent,View view,int position,long id){if(!callbacksMuted&&!CaptionService.isSessionActive())preferences.edit().putString("language",DemoLanguages.CODES[position]).apply();}public void onNothingSelected(AdapterView<?> parent){}});
        int volume=savedVolume();speechVolumeLabel=text("Voice volume · "+volume+"%",15,true,ink);add(options,speechVolumeLabel,8);
        speechVolume=new SeekBar(this);speechVolume.setId(View.generateViewId());speechVolume.setMax(100);speechVolume.setProgress(volume);speechVolume.setKeyProgressIncrement(5);speechVolume.setContentDescription("Translation volume");speechVolume.setThumbTintList(ColorStateList.valueOf(teal));speechVolume.setProgressTintList(ColorStateList.valueOf(teal));speechVolumeLabel.setLabelFor(speechVolume.getId());options.addView(speechVolume,new LinearLayout.LayoutParams(-1,dp(48)));
        if(Build.VERSION.SDK_INT>=30)speechVolume.setStateDescription(volume+"%");
        speechVolume.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onStartTrackingTouch(SeekBar bar){}public void onStopTrackingTouch(SeekBar bar){}public void onProgressChanged(SeekBar bar,int progress,boolean user){int value=clampVolume(progress);speechVolumeLabel.setText("Voice volume · "+value+"%");if(Build.VERSION.SDK_INT>=30)bar.setStateDescription(value+"%");if(user)preferences.edit().putInt("speechVolumePercent",value).apply();}});
        isolateOriginal=new Switch(this);isolateOriginal.setText("Mute original sound");isolateOriginal.setTextColor(ink);isolateOriginal.setTextSize(15);isolateOriginal.setMinHeight(dp(52));isolateOriginal.setContentDescription("Mute original media audio");tint(isolateOriginal);isolateOriginal.setChecked(preferences.getBoolean("isolateOriginal",false));
        isolateOriginal.setOnCheckedChangeListener((view,checked)->{if(!callbacksMuted&&!CaptionService.isSessionActive())preferences.edit().putBoolean("isolateOriginal",checked).apply();});options.addView(isolateOriginal);
        options.addView(text("Mutes phone media. Translation plays in call mode; volume buttons set its volume.",12,false,muted));
        activeHint=text("Change language and sound in the floating controls.",12,false,muted);activeHint.setVisibility(View.GONE);add(content,activeHint,8);
        status=text("Ready when you are.",14,false,muted);status.setMinHeight(dp(28));status.setMaxLines(2);status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);add(content,status,10);
        View space=new View(this);content.addView(space,new LinearLayout.LayoutParams(-1,0,1));
        primaryAction=addButton(content,"Start translating",true,v->{if(CaptionService.isSessionActive())stopTranslating();else begin("LIVE_CAPTURE");});
        addSessionButton(content,"Try a sample",false,"PREVIEW");syncControls();refreshSessionUi();
    }
    private void showSettings(){
        LinearLayout content=newPage(SETTINGS_PAGE);pageHeader(content,"Settings",HOME);
        addButton(content,"Restore sound",false,v->restoreSound());body(content,"Stops translation and restores the original media volume.");
        addSessionButton(content,"Translate a video",false,VIDEO);body(content,"Choose a local video to hear only the translated voice.");
        addButton(content,"Demo access",false,v->promptCode(()->{localMessage="Demo access is ready for this app session.";showSettings();}));body(content,hasCode()?"Ready for this app session.":"You’ll be asked for the access code when it’s needed.");
        addButton(content,"Demo tools",false,v->showTools());addButton(content,"About Veylo",false,v->showAbout());
        status=text(localMessage,14,false,muted);status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);add(content,status,14);refreshSessionUi();
    }
    private void showTools(){
        LinearLayout content=newPage(TOOLS);pageHeader(content,"Demo tools",SETTINGS_PAGE);
        add(content,text("Prepared sample",18,true,ink),14);body(content,"Captions written in advance. This sample does not listen to other apps.");
        content.addView(savedSwitch("Read sample captions aloud","voice",false));
        addSessionButton(content,"Play prepared sample",false,"PREVIEW");
        add(content,text("Audio capture check",18,true,ink),22);body(content,"Plays a sample on this phone and checks whether Android can capture it. No translation is requested.");addSessionButton(content,"Test audio capture",false,"SELF_TEST");
        addButton(content,"Stop translating",false,v->stopTranslating());
        add(content,text("Last session details",18,true,ink),22);technicalDetails=text("",13,false,muted);technicalDetails.setTextIsSelectable(true);add(content,technicalDetails,8);
        status=text(localMessage,14,false,muted);status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);add(content,status,14);refreshSessionUi();
    }
    private void showAbout(){
        LinearLayout content=newPage(ABOUT);pageHeader(content,"About Veylo",SETTINGS_PAGE);
        add(content,text("Veylo",28,true,teal),24);body(content,"Hear it in your language.");body(content,"Demo prototype · version 0.8.0");body(content,"Audio you share for live translation is sent for translation. Stop ends sharing. Some players restrict audio capture.");
        addButton(content,"Open website",false,v->{try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://veylo-demo.vercel.app")));}catch(RuntimeException error){outcome("No browser is available.");}});
        status=text(localMessage,14,false,muted);add(content,status,14);
    }
    private void pageHeader(LinearLayout content,String title,String backPage){
        LinearLayout header=row();Button back=makeButton("‹",false,v->showPage(backPage));back.setTextSize(26);back.setContentDescription("Back");header.addView(back,new LinearLayout.LayoutParams(dp(48),dp(48)));
        TextView heading=text(title,21,true,ink);LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,dp(48),1);params.leftMargin=dp(12);header.addView(heading,params);content.addView(header);
    }
    private Switch savedSwitch(String label,String key,boolean fallback){
        Switch toggle=new Switch(this);toggle.setText(label);toggle.setTextColor(ink);toggle.setTextSize(15);toggle.setMinHeight(dp(52));toggle.setChecked(preferences.getBoolean(key,fallback));toggle.setContentDescription(label);tint(toggle);toggle.setOnCheckedChangeListener((view,checked)->preferences.edit().putBoolean(key,checked).apply());return toggle;
    }
    private void begin(String action){
        if(CaptionService.isSessionActive()){outcome("Stop translating before starting another session.");return;}
        if(needsCode(action)&&CaptionService.isDemoCodeRejected()&&!codeIsReplacement)demoCode="";
        localMessage="";pendingAction=action;consentAction=null;continuePendingAction();refreshSessionUi();
    }
    private void continuePendingAction(){
        if(pendingAction==null||requestingPermissions||waitingForOverlaySettings)return;
        if(needsCode(pendingAction)&&!hasCode()){promptCode(this::continuePendingAction);return;}
        if(!Settings.canDrawOverlays(this)){explainOverlay();return;}
        ArrayList<String> needed=new ArrayList<>();
        if(needsCapture(pendingAction)&&checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)needed.add(Manifest.permission.RECORD_AUDIO);
        if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)needed.add(Manifest.permission.POST_NOTIFICATIONS);
        if(!needed.isEmpty()){requestingPermissions=true;requestPermissions(needed.toArray(new String[0]),PERMISSIONS);return;}
        afterPermissions();
    }
    private void explainOverlay(){
        if(dialog!=null&&dialog.isShowing())return;
        AlertDialog prompt=new AlertDialog.Builder(this).setTitle("Allow floating captions").setMessage("Veylo needs permission to show captions and controls above the app you’re watching.")
            .setPositiveButton("Open settings",(which,button)->{waitingForOverlaySettings=true;try{startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,Uri.parse("package:"+getPackageName())));}catch(RuntimeException error){waitingForOverlaySettings=false;cancelPending("Couldn’t open floating-caption settings.");}})
            .setNegativeButton("Cancel",(which,button)->cancelPending("Setup cancelled.")).create();
        dialog=prompt;prompt.setOnCancelListener(which->cancelPending("Setup cancelled."));prompt.setOnDismissListener(which->{if(dialog==prompt)dialog=null;});prompt.show();
    }
    private void afterPermissions(){
        if(pendingAction==null)return;
        if(needsCapture(pendingAction)&&checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED){cancelPending("Audio permission is needed to translate what’s playing.");return;}
        if(needsCode(pendingAction)&&!hasCode()){promptCode(this::afterPermissions);return;}
        if(VIDEO.equals(pendingAction)){
            pendingAction=null;codeIsReplacement=false;
            try{startActivity(new Intent(this,ControlledDemoActivity.class).putExtra("language",selectedLanguage()).putExtra("demoCode",demoCode));}catch(RuntimeException error){outcome("Couldn’t open the video player. Try again.");}refreshSessionUi();return;
        }
        if("PREVIEW".equals(pendingAction)){pendingAction=null;launch(new Intent(this,CaptionService.class).setAction("PREVIEW"));return;}
        explainSharing();
    }
    private void explainSharing(){
        if(dialog!=null&&dialog.isShowing())return;
        String note="SELF_TEST".equals(pendingAction)?"Veylo will check its sample audio on this phone. Android will ask what to share.":"Audio from what you play is sent for translation. Android will ask what to share next.";
        AlertDialog prompt=new AlertDialog.Builder(this).setTitle("Share audio").setMessage(note).setPositiveButton("Continue",(which,button)->{
            consentAction=pendingAction;pendingAction=null;
            try{MediaProjectionManager manager=(MediaProjectionManager)getSystemService(MEDIA_PROJECTION_SERVICE);Intent consent=Build.VERSION.SDK_INT>=34?manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay()):manager.createScreenCaptureIntent();startActivityForResult(consent,SHARE_AUDIO);}
            catch(RuntimeException error){consentAction=null;outcome("Couldn’t start audio sharing. Try again.");}
        }).setNegativeButton("Cancel",(which,button)->cancelPending("Sharing cancelled.")).create();
        dialog=prompt;prompt.setOnCancelListener(which->cancelPending("Sharing cancelled."));prompt.setOnDismissListener(which->{if(dialog==prompt)dialog=null;});prompt.show();
    }
    private void promptCode(Runnable continuation){
        if(dialog!=null&&dialog.isShowing())return;
        EditText input=new EditText(this);input.setHint("Demo access code");input.setContentDescription("Demo access code");input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);input.setSingleLine(true);input.setSaveEnabled(false);input.setSaveFromParentEnabled(false);input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);input.setImeOptions(EditorInfo.IME_ACTION_DONE|EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING|EditorInfo.IME_FLAG_NO_EXTRACT_UI);input.setPadding(dp(18),dp(14),dp(18),dp(14));
        LinearLayout holder=column();holder.setPadding(dp(18),dp(4),dp(18),0);holder.addView(input,new LinearLayout.LayoutParams(-1,dp(56)));
        AlertDialog prompt=new AlertDialog.Builder(this).setTitle("Demo access").setMessage("Enter the code for this demo. It stays in memory for this screen session.").setView(holder).setPositiveButton("Continue",null).setNegativeButton("Cancel",(which,button)->cancelPending("Setup cancelled.")).create();
        dialog=prompt;prompt.setOnCancelListener(which->cancelPending("Setup cancelled."));prompt.setOnDismissListener(which->{input.setText("");if(dialog==prompt)dialog=null;});
        prompt.setOnShowListener(which->{prompt.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view->{String value=input.getText().toString().trim();if(value.length()<12||value.length()>128){input.setError("Enter the demo access code.");return;}demoCode=value;codeIsReplacement=CaptionService.isDemoCodeRejected();prompt.dismiss();main.post(continuation);});input.requestFocus();});
        prompt.show();if(prompt.getWindow()!=null){prompt.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);prompt.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);}
    }
    private void launch(Intent intent){
        String action=intent.getAction();intent.putExtra("voice","LIVE_CAPTURE".equals(action)||preferences.getBoolean("voice",false));intent.putExtra("language",selectedLanguage());intent.putExtra("isolateOriginal","LIVE_CAPTURE".equals(action)&&preferences.getBoolean("isolateOriginal",false));
        if("LIVE_CAPTURE".equals(action)){intent.putExtra("demoCode",demoCode);codeIsReplacement=false;}
        try{localMessage="";startForegroundService(intent);}catch(RuntimeException error){outcome("Couldn’t start. Please try again.");}
        refreshSessionUi();
    }
    private void cancelPending(String message){pendingAction=null;consentAction=null;waitingForOverlaySettings=false;requestingPermissions=false;outcome(message);refreshSessionUi();}
    private void stopTranslating(){pendingAction=null;consentAction=null;waitingForStop=CaptionService.isSessionActive();Intent stop=new Intent(this,CaptionService.class);if(waitingForStop)startService(stop.setAction("STOP"));else stopService(stop);outcome(waitingForStop?"Stopping…":"Stopped.");refreshSessionUi();}
    private void restoreSound(){stopTranslating();main.postDelayed(()->{boolean restored=OriginalAudioIsolation.recover(this);waitingForStop=false;outcome(restored?"Original sound restored.":"Couldn’t restore sound. Try again.");},400);}
    private boolean needsCode(String action){return "LIVE_CAPTURE".equals(action)||VIDEO.equals(action);}
    private boolean needsCapture(String action){return "LIVE_CAPTURE".equals(action)||"SELF_TEST".equals(action);}
    private boolean hasCode(){return demoCode.length()>=12&&demoCode.length()<=128;}
    private String selectedLanguage(){String code=preferences.getString("language","mr");for(String allowed:DemoLanguages.CODES)if(allowed.equals(code))return code;return "mr";}
    private int savedVolume(){return clampVolume(preferences.getInt("speechVolumePercent",100));}
    private int clampVolume(int value){return Math.max(0,Math.min(100,value));}
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results){super.onRequestPermissionsResult(request,permissions,results);if(request==PERMISSIONS){requestingPermissions=false;if(results.length==0)cancelPending("Permission request cancelled.");else afterPermissions();}}
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);if(request!=SHARE_AUDIO)return;
        final String action=consentAction;consentAction=null;
        if(result!=RESULT_OK||data==null||action==null){outcome("Sharing cancelled.");refreshSessionUi();return;}
        Runnable start=()->launch(new Intent(this,CaptionService.class).setAction(action).putExtra("resultCode",result).putExtra("projectionData",data));
        if(needsCode(action)&&!hasCode())promptCode(start);else start.run();
    }
    @Override protected void onResume(){
        super.onResume();resumed=true;syncControls();main.removeCallbacks(poll);main.post(poll);
        if(waitingForOverlaySettings){waitingForOverlaySettings=false;main.post(()->{if(pendingAction==null)return;if(Settings.canDrawOverlays(this))continuePendingAction();else cancelPending("Floating captions weren’t enabled.");});}
        else if(resumePending){resumePending=false;main.post(this::continuePendingAction);}
    }
    @Override protected void onPause(){resumed=false;main.removeCallbacks(poll);super.onPause();}
    @Override protected void onDestroy(){resumed=false;main.removeCallbacksAndMessages(null);if(dialog!=null)dialog.dismiss();demoCode="";codeIsReplacement=false;super.onDestroy();}
    @Override protected void onSaveInstanceState(Bundle saved){saved.putString("page",page);saved.putString("pendingAction",pendingAction);saved.putString("consentAction",consentAction);saved.putBoolean("waitingForOverlaySettings",waitingForOverlaySettings);saved.putBoolean("requestingPermissions",requestingPermissions);super.onSaveInstanceState(saved);}
    @Override public void onBackPressed(){if(TOOLS.equals(page)||ABOUT.equals(page))showSettings();else if(!HOME.equals(page))showHome();else super.onBackPressed();}
    private void syncControls(){
        callbacksMuted=true;
        if(language!=null){String selected=selectedLanguage();for(int i=0;i<DemoLanguages.CODES.length;i++)if(DemoLanguages.CODES[i].equals(selected)&&language.getSelectedItemPosition()!=i)language.setSelection(i);}
        if(speechVolume!=null&&speechVolume.getProgress()!=savedVolume())speechVolume.setProgress(savedVolume());
        if(isolateOriginal!=null&&isolateOriginal.isChecked()!=preferences.getBoolean("isolateOriginal",false))isolateOriginal.setChecked(preferences.getBoolean("isolateOriginal",false));
        callbacksMuted=false;
    }
    private void refreshSessionUi(){
        syncControls();boolean active=CaptionService.isSessionActive(),busy=pendingAction!=null||consentAction!=null;
        if(waitingForStop&&!active){waitingForStop=false;localMessage="Stopped.";}
        if(primaryAction!=null){primaryAction.setText(active?"Stop translating":"Start translating");primaryAction.setEnabled(!waitingForStop&&(active||!busy));primaryAction.setAlpha(primaryAction.isEnabled()?1f:.5f);}
        if(language!=null){language.setEnabled(!active&&!busy);language.setAlpha(language.isEnabled()?1f:.55f);}if(isolateOriginal!=null){isolateOriginal.setEnabled(!active&&!busy);isolateOriginal.setAlpha(isolateOriginal.isEnabled()?1f:.55f);}if(activeHint!=null){activeHint.setText("PREVIEW".equals(CaptionService.getSessionAction())?"Stop the sample to change its language.":"Change language and sound in the floating controls.");activeHint.setVisibility(active?View.VISIBLE:View.GONE);}
        for(Button button:sessionButtons){button.setEnabled(!active&&!busy);button.setAlpha(button.isEnabled()?1f:.5f);}
        if(status!=null){String serviceMessage=CaptionService.getUserStatus();String message=localMessage;
            if(waitingForStop)message="Stopping…";else if(active)message=serviceMessage==null||serviceMessage.isEmpty()?("PREVIEW".equals(CaptionService.getSessionAction())?"Sample is playing.":"Translation is active."):serviceMessage;
            else if(message.isEmpty())message=serviceMessage==null||serviceMessage.isEmpty()?"Ready when you are.":serviceMessage;
            if(!message.contentEquals(status.getText()))status.setText(message);
        }
        if(technicalDetails!=null){String details=getSharedPreferences("aika-status",0).getString("lastStatus","");technicalDetails.setText(details.isEmpty()?"No session details yet.":details);}
    }
    private void outcome(String message){localMessage=message;if(status!=null)status.setText(message);}
    private LinearLayout column(){LinearLayout layout=new LinearLayout(this);layout.setOrientation(LinearLayout.VERTICAL);return layout;}
    private LinearLayout row(){LinearLayout layout=new LinearLayout(this);layout.setGravity(Gravity.CENTER_VERTICAL);return layout;}
    private TextView text(String value,int size,boolean bold,int color){TextView view=new TextView(this);view.setText(value);view.setTextSize(size);view.setTextColor(color);view.setGravity(Gravity.CENTER_VERTICAL);if(bold)view.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));return view;}
    private void body(LinearLayout parent,String value){TextView view=text(value,14,false,muted);view.setLineSpacing(dp(3),1);add(parent,view,8);}
    private void add(LinearLayout parent,View child,int top){LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);params.topMargin=dp(top);parent.addView(child,params);}
    private Button makeButton(String label,boolean prominent,View.OnClickListener listener){Button button=new Button(this);button.setText(label);button.setAllCaps(false);button.setTextSize(16);button.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));button.setTextColor(prominent?Color.WHITE:teal);button.setPadding(dp(12),0,dp(12),0);button.setMinHeight(dp(48));button.setMinimumHeight(dp(48));button.setMinWidth(dp(48));button.setMinimumWidth(dp(48));button.setElevation(0);button.setBackground(new RippleDrawable(ColorStateList.valueOf(Color.argb(32,80,130,110)),shape(prominent?teal:Color.TRANSPARENT,16,!prominent),null));button.setOnClickListener(listener);return button;}
    private Button addButton(LinearLayout parent,String label,boolean prominent,View.OnClickListener listener){Button button=makeButton(label,prominent,listener);LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,dp(prominent?56:52));params.topMargin=dp(12);parent.addView(button,params);return button;}
    private void addSessionButton(LinearLayout parent,String label,boolean prominent,String action){sessionButtons.add(addButton(parent,label,prominent,v->begin(action)));}
    private void tint(Switch toggle){toggle.setThumbTintList(new ColorStateList(new int[][]{new int[]{android.R.attr.state_checked},new int[]{}},new int[]{teal,Color.rgb(160,176,166)}));toggle.setTrackTintList(new ColorStateList(new int[][]{new int[]{android.R.attr.state_checked},new int[]{}},new int[]{Color.argb(110,Color.red(teal),Color.green(teal),Color.blue(teal)),Color.rgb(202,218,207)}));}
    private GradientDrawable shape(int color,int radius,boolean border){GradientDrawable drawable=new GradientDrawable();drawable.setColor(color);drawable.setCornerRadius(dp(radius));if(border)drawable.setStroke(dp(1),line);return drawable;}
    private int dp(int value){return(int)(value*getResources().getDisplayMetrics().density+.5f);}
}
