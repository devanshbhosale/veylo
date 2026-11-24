package dev.aika.match;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/** Text-only match subtitles and a separate, bounded floating controller. */
public final class IslandOverlay {
    // Caption is a current-phrase input. Subtitle renders its readable two-line page.
    // Keeping these separate permits wrapping without rewriting the service's transcript.
    public final TextView caption, original, state, meter, mode, voiceState;
    private final Context context;
    private final WindowManager windows;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LinearLayout subtitles, panel, details, appearance, secondarySettings;
    private final ControllerLayout controller;
    private final TextView subtitle, provenance, controllerStatus, textSizeLabel, positionLabel, speechVolumeLabel, originalAudioNote;
    private final SeekBar speechVolumeControl;
    private final FrameLayout dotContainer;
    private final Button dot, settingsButton, appearanceButton, detailsButton;
    private final Switch voiceToggle, captionsToggle, originalAudioToggle;
    private final Spinner languageChooser;
    private final BoundedScrollView controlsScroll;
    private final WindowManager.LayoutParams captionPosition, controllerPosition;
    private final Consumer<Boolean> onVoiceToggle;
    private final Runnable onStop;
    private Consumer<String> onLanguageChange;
    private Consumer<Boolean> onOriginalAudioToggle;
    private IntConsumer onSpeechVolumeChange;
    private final boolean preview, selfTest;
    private final int ink=Color.rgb(249,251,250), muted=Color.rgb(180,190,184), accent=Color.rgb(188,231,203);
    private final String[] languageCodes={"mr","hi","ta"};
    private final String[] languageNames={"मराठी","हिन्दी","தமிழ்"};
    private String language="mr", currentPhrase="", sessionStatus="Connecting…";
    // Captions start 88 dp up, clear of app buttons and video controls; Subtitle style can still move them.
    private static final int CAPTION_PAD=14, MIN_OFFSET=16, DEFAULT_OFFSET=88;
    private int pageStart, pageEnd, textSize=22, bottomOffset=DEFAULT_OFFSET, dotY;
    private int screenWidth, screenHeight, safeLeft, safeRight, safeTop, safeBottom;
    private int lastCaptionX=-1,lastCaptionY=-1,lastCaptionWidth=-1,lastControllerX=-1,lastControllerY=-1,lastControllerWidth=-1,lastControllerFlags=-1;
    private float lastCaptionAlpha=-1;
    private boolean attached, disposed, controlsOpen, dockRight=true, captionsVisible=true, callbacksMuted, updateFinal=true, selectingLanguage, dragging;
    private final CaptionLifetime captionLifetime=new CaptionLifetime();
    private final Runnable expireCaption=this::expireCaption;
    private final Runnable advancePage=this::advancePage;
    private final Runnable hideControls=()->{if(!selectingLanguage&&!touchExploration())setControlsOpen(false);};

    public IslandOverlay(Context context,boolean preview,boolean selfTest,boolean voiceEnabled,
                         Consumer<Boolean> onVoiceToggle,Runnable onStop) {
        this.context=context;this.preview=preview;this.selfTest=selfTest;
        this.onVoiceToggle=onVoiceToggle;this.onStop=onStop;
        windows=(WindowManager)context.getSystemService(Context.WINDOW_SERVICE);

        subtitles=column();subtitles.setGravity(Gravity.CENTER);subtitles.setPadding(dp(4),dp(2),dp(4),dp(2));
        provenance=label(preview?"Sample · not live":selfTest?"Checking audio":"",10,false);
        provenance.setGravity(Gravity.CENTER);provenance.setShadowLayer(dp(2),0,dp(1),Color.BLACK);
        provenance.setVisibility(preview||selfTest?View.VISIBLE:View.GONE);subtitles.addView(provenance);
        subtitle=label("",textSize,true);subtitle.setGravity(Gravity.CENTER);
        subtitle.setTextLocale(new Locale(language,"IN"));subtitle.setLineSpacing(dp(2),1f);
        // Dark rounded box hugging the text keeps captions readable over busy video, ads and scoreboards.
        subtitle.setShadowLayer(dp(2),0,dp(1),Color.BLACK);subtitle.setPadding(dp(CAPTION_PAD),dp(5),dp(CAPTION_PAD),dp(7));
        // Window alpha .72 lightens everything, so the box itself is near-opaque to end up about 65% dark on screen.
        subtitle.setBackground(shape(Color.argb(230,0,0,0),14,false));
        subtitle.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);subtitles.addView(subtitle,new LinearLayout.LayoutParams(-2,-2));
        // Non-touchable captions stay below Android's standard obscuring-opacity threshold.
        captionPosition=overlayPosition(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);
        captionPosition.alpha=.72f;captionPosition.width=0;

        controller=new ControllerLayout();controller.setOrientation(LinearLayout.VERTICAL);controller.setGravity(Gravity.RIGHT);
        controller.setFocusableInTouchMode(true);controller.setOnKeyListener((view,key,event)->{
            if(controlsOpen&&(key==KeyEvent.KEYCODE_BACK||key==KeyEvent.KEYCODE_ESCAPE)){if(event.getAction()==KeyEvent.ACTION_UP)setControlsOpen(false);return true;}return false;
        });
        panel=column();panel.setPadding(dp(12),dp(3),dp(12),dp(10));panel.setBackground(shape(Color.rgb(20,26,22),22,true));
        LinearLayout heading=row();TextView brand=label("Veylo",16,true);brand.setTextColor(accent);heading.addView(brand,new LinearLayout.LayoutParams(0,dp(48),1));
        Button close=button("×","Close Veylo controls");close.setTextSize(22);close.setBackgroundColor(Color.TRANSPARENT);close.setOnClickListener(view->setControlsOpen(false));heading.addView(close,new LinearLayout.LayoutParams(dp(48),dp(48)));panel.addView(heading);
        controlsScroll=new BoundedScrollView(context);controlsScroll.setVerticalScrollBarEnabled(false);
        LinearLayout controls=column();controlsScroll.addView(controls);panel.addView(controlsScroll,new LinearLayout.LayoutParams(-1,-2));
        controllerStatus=label(preview?"Sample · not live":selfTest?"Checking audio":sessionStatus,12,false);controllerStatus.setTextColor(muted);controllerStatus.setMaxLines(2);controllerStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);controllerStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);controls.addView(controllerStatus);
        LinearLayout languages=row();TextView languageLabel=label("Listen in",13,false);languages.addView(languageLabel,new LinearLayout.LayoutParams(0,dp(48),1));
        languageChooser=new Spinner(context,Spinner.MODE_DROPDOWN);
        ArrayAdapter<String> adapter=new ArrayAdapter<String>(context,android.R.layout.simple_spinner_item,languageNames){
            @Override public View getView(int position,View convert,android.view.ViewGroup parent){TextView view=(TextView)super.getView(position,convert,parent);view.setTextColor(ink);view.setTextSize(16);return view;}
            @Override public View getDropDownView(int position,View convert,android.view.ViewGroup parent){TextView view=(TextView)super.getDropDownView(position,convert,parent);view.setTextColor(Color.rgb(20,26,22));view.setTextSize(16);view.setMinHeight(dp(48));return view;}
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);languageChooser.setAdapter(adapter);languageChooser.setContentDescription("Listen in");languageChooser.setEnabled(false);
        languages.addView(languageChooser,new LinearLayout.LayoutParams(dp(150),dp(48)));controls.addView(languages);
        languageChooser.setOnTouchListener((view,event)->{if(event.getActionMasked()==MotionEvent.ACTION_DOWN){selectingLanguage=true;main.removeCallbacks(hideControls);}return false;});
        languageChooser.setOnKeyListener((view,key,event)->{if(event.getAction()==KeyEvent.ACTION_DOWN&&(key==KeyEvent.KEYCODE_DPAD_CENTER||key==KeyEvent.KEYCODE_ENTER)){selectingLanguage=true;main.removeCallbacks(hideControls);}return false;});
        languageChooser.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            public void onItemSelected(AdapterView<?> parent,View view,int position,long id){
                selectingLanguage=false;String selected=languageCodes[position];
                if(!callbacksMuted&&!selected.equals(language)&&onLanguageChange!=null){setLanguage(selected);onLanguageChange.accept(selected);}armControls();
            }
            public void onNothingSelected(AdapterView<?> parent){selectingLanguage=false;armControls();}
        });
        voiceToggle=new Switch(context);voiceToggle.setText("Voice");voiceToggle.setTextColor(ink);voiceToggle.setTextSize(13);voiceToggle.setMinHeight(dp(48));voiceToggle.setChecked(voiceEnabled);voiceToggle.setEnabled(!selfTest);tintSwitch(voiceToggle);voiceToggle.setContentDescription("Voice");controls.addView(voiceToggle);
        voiceToggle.setOnCheckedChangeListener((view,checked)->{if(!callbacksMuted)onVoiceToggle.accept(checked);armControls();});
        speechVolumeLabel=label("Voice volume · 100%",13,false);controls.addView(speechVolumeLabel);
        speechVolumeControl=new SeekBar(context);speechVolumeControl.setId(View.generateViewId());speechVolumeControl.setMax(100);speechVolumeControl.setProgress(100);speechVolumeControl.setKeyProgressIncrement(5);speechVolumeControl.setContentDescription("Voice volume");speechVolumeControl.setThumbTintList(ColorStateList.valueOf(accent));speechVolumeControl.setProgressTintList(ColorStateList.valueOf(accent));speechVolumeControl.setEnabled(false);speechVolumeLabel.setLabelFor(speechVolumeControl.getId());controls.addView(speechVolumeControl,new LinearLayout.LayoutParams(-1,dp(48)));
        speechVolumeControl.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar bar){main.removeCallbacks(hideControls);}
            public void onStopTrackingTouch(SeekBar bar){armControls();}
            public void onProgressChanged(SeekBar bar,int value,boolean user){int percent=Math.max(0,Math.min(100,value));speechVolumeLabel.setText("Voice volume · "+percent+"%");if(Build.VERSION.SDK_INT>=30)bar.setStateDescription(percent+"%");if(user&&!callbacksMuted&&onSpeechVolumeChange!=null)onSpeechVolumeChange.accept(percent);}
        });
        originalAudioToggle=new Switch(context);originalAudioToggle.setText("Mute original sound");originalAudioToggle.setTextColor(ink);originalAudioToggle.setTextSize(13);originalAudioToggle.setMinHeight(dp(48));tintSwitch(originalAudioToggle);originalAudioToggle.setContentDescription("Mute original sound");originalAudioToggle.setVisibility(View.GONE);controls.addView(originalAudioToggle);
        originalAudioNote=label("Mutes phone media. Translation plays in call mode; volume buttons set its volume.",12,false);originalAudioNote.setTextColor(muted);originalAudioNote.setVisibility(View.GONE);controls.addView(originalAudioNote);
        originalAudioToggle.setOnCheckedChangeListener((view,checked)->{if(!callbacksMuted&&onOriginalAudioToggle!=null)onOriginalAudioToggle.accept(checked);armControls();});
        captionsToggle=new Switch(context);captionsToggle.setText("Subtitles");captionsToggle.setTextColor(ink);captionsToggle.setTextSize(13);captionsToggle.setMinHeight(dp(48));captionsToggle.setChecked(true);tintSwitch(captionsToggle);captionsToggle.setContentDescription("Subtitles");controls.addView(captionsToggle);
        captionsToggle.setOnCheckedChangeListener((view,checked)->{if(!callbacksMuted)setCaptionVisible(checked);armControls();});
        settingsButton=button("Settings","Show translation settings");settingsButton.setTextSize(13);if(Build.VERSION.SDK_INT>=30)settingsButton.setStateDescription("Collapsed");controls.addView(settingsButton,new LinearLayout.LayoutParams(-1,dp(48)));
        secondarySettings=column();secondarySettings.setPadding(0,dp(8),0,0);secondarySettings.setVisibility(View.GONE);controls.addView(secondarySettings);
        LinearLayout disclosure=row();appearanceButton=button("Subtitle style","Show subtitle style settings");detailsButton=button("Details","Show English and capture details");
        appearanceButton.setTextSize(12);detailsButton.setTextSize(12);disclosure.addView(appearanceButton,new LinearLayout.LayoutParams(0,dp(48),1));
        LinearLayout.LayoutParams detailParams=new LinearLayout.LayoutParams(0,dp(48),1);detailParams.leftMargin=dp(6);disclosure.addView(detailsButton,detailParams);secondarySettings.addView(disclosure);
        appearance=column();appearance.setVisibility(View.GONE);textSizeLabel=label("Text size · 22",12,false);appearance.addView(textSizeLabel);
        SeekBar sizeControl=new SeekBar(context);sizeControl.setMax(12);sizeControl.setProgress(textSize-18);sizeControl.setContentDescription("Caption text size");appearance.addView(sizeControl,new LinearLayout.LayoutParams(-1,dp(48)));
        sizeControl.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onStartTrackingTouch(SeekBar bar){main.removeCallbacks(hideControls);}public void onStopTrackingTouch(SeekBar bar){armControls();}public void onProgressChanged(SeekBar bar,int value,boolean user){textSize=18+value;subtitle.setTextSize(textSize);textSizeLabel.setText("Text size · "+textSize);pageStart=0;renderCaption();}});
        positionLabel=label("Subtitle position",12,false);appearance.addView(positionLabel);
        SeekBar offsetControl=new SeekBar(context);offsetControl.setMax(144);offsetControl.setProgress(bottomOffset-MIN_OFFSET);offsetControl.setContentDescription("Subtitle position");appearance.addView(offsetControl,new LinearLayout.LayoutParams(-1,dp(48)));
        offsetControl.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onStartTrackingTouch(SeekBar bar){main.removeCallbacks(hideControls);}public void onStopTrackingTouch(SeekBar bar){armControls();}public void onProgressChanged(SeekBar bar,int value,boolean user){bottomOffset=MIN_OFFSET+value;layoutWindows();}});
        secondarySettings.addView(appearance);
        details=column();details.setPadding(0,dp(8),0,dp(4));details.setVisibility(View.GONE);
        original=label(preview?"The bowler comes in.":"",13,false);original.setTextLocale(Locale.ENGLISH);details.addView(label("Original English",11,true));details.addView(original);
        state=label(preview?"A written example. No audio is being translated.":selfTest?"Playing the sample. This takes about 12 seconds.":"Connecting…",12,false);state.setTextColor(muted);details.addView(state);
        mode=label(preview?"Sample · not live":selfTest?"Audio check":"Audio translation",11,true);details.addView(mode);
        meter=label(preview?"No audio input":"Waiting for audio",11,false);meter.setTextColor(muted);details.addView(meter);
        voiceState=label("Voice and subtitles can be used separately.",11,false);voiceState.setTextColor(accent);details.addView(voiceState);secondarySettings.addView(details);
        settingsButton.setOnClickListener(view->{boolean open=secondarySettings.getVisibility()!=View.VISIBLE;secondarySettings.setVisibility(open?View.VISIBLE:View.GONE);settingsButton.setContentDescription(open?"Hide translation settings":"Show translation settings");if(Build.VERSION.SDK_INT>=30)settingsButton.setStateDescription(open?"Expanded":"Collapsed");armControls();layoutWindows();});
        appearanceButton.setOnClickListener(view->{appearance.setVisibility(appearance.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE);appearanceButton.setContentDescription(appearance.getVisibility()==View.VISIBLE?"Hide subtitle style settings":"Show subtitle style settings");armControls();layoutWindows();});
        detailsButton.setOnClickListener(view->{details.setVisibility(details.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE);detailsButton.setContentDescription(details.getVisibility()==View.VISIBLE?"Hide English and capture details":"Show English and capture details");armControls();layoutWindows();});
        Button stop=button("Stop translating","Stop translating");stop.setTextColor(Color.rgb(255,191,182));stop.setBackground(shape(Color.rgb(57,34,30),14,false));stop.setOnClickListener(view->onStop.run());LinearLayout.LayoutParams stopParams=new LinearLayout.LayoutParams(-1,dp(48));stopParams.topMargin=dp(8);panel.addView(stop,stopParams);
        controller.addView(panel,new LinearLayout.LayoutParams(-1,-2));panel.setVisibility(View.GONE);

        dotContainer=new FrameLayout(context);TextView glyph=label("V",16,true);glyph.setTextColor(accent);glyph.setGravity(Gravity.CENTER);glyph.setPadding(0,0,0,0);glyph.setBackground(shape(Color.rgb(24,35,28),24,true));glyph.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams glyphSize=new FrameLayout.LayoutParams(dp(24),dp(24),Gravity.CENTER);dotContainer.addView(glyph,glyphSize);
        dot=button("","Open Veylo controls");dot.setBackgroundColor(Color.TRANSPARENT);dot.setOnClickListener(view->setControlsOpen(!controlsOpen));dotContainer.addView(dot,new FrameLayout.LayoutParams(-1,-1));controller.addView(dotContainer,new LinearLayout.LayoutParams(dp(48),dp(48)));
        controllerPosition=overlayPosition(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL|WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH);
        controllerPosition.width=dp(48);controllerPosition.x=0;controllerPosition.y=0;
        dot.setOnTouchListener(new View.OnTouchListener(){int x,y;float downX,downY;boolean moved;
            public boolean onTouch(View view,MotionEvent event){switch(event.getActionMasked()){
                case MotionEvent.ACTION_DOWN:x=controllerPosition.x+(controlsOpen?controllerPosition.width-dp(48):0);y=controllerPosition.y+(controlsOpen?controller.getHeight()-dp(48):0);downX=event.getRawX();downY=event.getRawY();moved=false;main.removeCallbacks(hideControls);return true;
                case MotionEvent.ACTION_MOVE:float dx=event.getRawX()-downX,dy=event.getRawY()-downY;if(Math.hypot(dx,dy)>ViewConfiguration.get(context).getScaledTouchSlop())moved=true;if(moved){dragging=true;if(controlsOpen)setControlsOpen(false);controllerPosition.x=x+(int)dx;controllerPosition.y=y+(int)dy;clampController();dotY=controllerPosition.y;applyController();}return true;
                case MotionEvent.ACTION_UP:dragging=false;if(moved){dotY=controllerPosition.y;dockRight=controllerPosition.x+dp(24)>screenWidth/2;controllerPosition.x=dockRight?screenWidth-safeRight-dp(48):safeLeft;clampController();applyController();}else view.performClick();return true;
                case MotionEvent.ACTION_CANCEL:dragging=false;dotY=controllerPosition.y;armControls();return true;
                default:return false;
            }}
        });
        controller.setOnTouchListener((view,event)->{if(event.getActionMasked()==MotionEvent.ACTION_OUTSIDE&&controlsOpen){setControlsOpen(false);return true;}return false;});
        caption=label("",textSize,false);caption.addTextChangedListener(watcher(()->receiveCaption(updateFinal)));
        mode.addTextChangedListener(watcher(this::updateControllerStatus));state.addTextChangedListener(watcher(this::updateControllerStatus));
        subtitles.addOnLayoutChangeListener((view,l,t,r,b,ol,ot,or,ob)->{if(attached&&(r-l!=or-ol||b-t!=ob-ot))layoutWindows();});
        controller.addOnLayoutChangeListener((view,l,t,r,b,ol,ot,or,ob)->{if(attached&&(r-l!=or-ol||b-t!=ob-ot))layoutWindows();});
        controller.setOnApplyWindowInsetsListener((view,insets)->{int w=screenWidth,h=screenHeight,left=safeLeft,right=safeRight,top=safeTop,bottom=safeBottom;bounds();if(w!=screenWidth||h!=screenHeight||left!=safeLeft||right!=safeRight||top!=safeTop||bottom!=safeBottom)layoutWindows();return insets;});
        bounds();dotY=Math.max(safeTop,screenHeight/2-dp(24));controllerPosition.y=dotY;
        layoutWindows();if(preview)caption.setText("गोलंदाज चेंडू टाकण्यासाठी धावत येतो.");else if(selfTest)caption.setText("आवाजाची तपासणी सुरू आहे.");
    }

    public void show(){
        if(attached||disposed)return;
        try{windows.addView(subtitles,captionPosition);windows.addView(controller,controllerPosition);attached=true;controller.requestApplyInsets();layoutWindows();if(selfTest)showControls();}
        catch(RuntimeException error){try{windows.removeView(subtitles);}catch(RuntimeException ignored){}try{windows.removeView(controller);}catch(RuntimeException ignored){}throw error;}
    }
    public void dismiss(){
        if(disposed)return;disposed=true;main.removeCallbacksAndMessages(null);captionLifetime.speaking(false,SystemClock.elapsedRealtime());captionLifetime.clear();currentPhrase="";caption.setText("");original.setText("");subtitle.setText("");
        if(attached){attached=false;try{windows.removeView(subtitles);}catch(RuntimeException ignored){}try{windows.removeView(controller);}catch(RuntimeException ignored){}}
        onLanguageChange=null;onOriginalAudioToggle=null;onSpeechVolumeChange=null;
    }
    public void onConfigurationChanged(){if(disposed)return;bounds();pageStart=0;renderCaption();layoutWindows();}
    public void showControls(){setControlsOpen(true);}
    /** The primary status stays separate from provider and capture diagnostics. */
    public void setSessionStatus(String text){if(disposed)return;sessionStatus=text==null||text.trim().isEmpty()?"Connecting…":text.trim().replaceAll("\\s+"," ");updateControllerStatus();}
    public void setOnLanguageChange(Consumer<String> listener){onLanguageChange=listener;languageChooser.setEnabled(listener!=null&&!preview&&!selfTest);}
    public void setLanguage(String code){
        int index=-1;for(int i=0;i<languageCodes.length;i++)if(languageCodes[i].equals(code))index=i;if(index<0)throw new IllegalArgumentException("Unsupported translation language");
        if(!language.equals(code)){language=code;clearCaption();}callbacksMuted=true;languageChooser.setSelection(index,false);callbacksMuted=false;subtitle.setTextLocale(new Locale(code,"IN"));
    }
    public void setVoiceEnabled(boolean enabled){callbacksMuted=true;voiceToggle.setChecked(enabled);callbacksMuted=false;}
    /** Controls translated speech only; changing this value never toggles translated audio or original-media isolation. */
    public void setSpeechVolumeControl(int percent,IntConsumer listener){onSpeechVolumeChange=listener;int value=Math.max(0,Math.min(100,percent));speechVolumeControl.setProgress(value);speechVolumeLabel.setText("Voice volume · "+value+"%");if(Build.VERSION.SDK_INT>=30)speechVolumeControl.setStateDescription(value+"%");speechVolumeControl.setEnabled(listener!=null&&!selfTest);}
    /** A non-null callback exposes the experimental original-media control; checked is initial state. */
    public void setOriginalAudioControl(boolean checked,Consumer<Boolean> listener){onOriginalAudioToggle=listener;callbacksMuted=true;originalAudioToggle.setChecked(checked);callbacksMuted=false;originalAudioToggle.setVisibility(listener==null?View.GONE:View.VISIBLE);originalAudioNote.setVisibility(listener==null?View.GONE:View.VISIBLE);originalAudioToggle.setEnabled(listener!=null);layoutWindows();}
    public void setOriginalAudioEnabled(boolean enabled){callbacksMuted=true;originalAudioToggle.setChecked(enabled);callbacksMuted=false;}
    public void setCaptionVisible(boolean visible){captionsVisible=visible;callbacksMuted=true;captionsToggle.setChecked(visible);callbacksMuted=false;layoutWindows();}
    /** Use false for changing Live transcript fragments and true for a complete readable phrase. */
    public void updateCaption(String value,boolean finalPhrase){updateFinal=finalPhrase;caption.setText(value==null?"":value);updateFinal=true;}
    public void setSpeechActive(boolean active){captionLifetime.speaking(active,SystemClock.elapsedRealtime());if(!currentPhrase.isEmpty()){main.removeCallbacks(expireCaption);main.postDelayed(expireCaption,Math.max(1,captionLifetime.delay(SystemClock.elapsedRealtime(),pageEnd<currentPhrase.length())));}}
    public void clearCaption(){main.removeCallbacks(expireCaption);main.removeCallbacks(advancePage);currentPhrase="";pageStart=pageEnd=0;caption.setText("");subtitle.setText("");original.setText("");captionLifetime.clear();layoutWindows();}

    private void receiveCaption(boolean finalPhrase){
        main.removeCallbacks(expireCaption);main.removeCallbacks(advancePage);
        String next=caption.getText().toString().trim();boolean appending=!currentPhrase.isEmpty()&&next.startsWith(currentPhrase);
        currentPhrase=next;captionLifetime.replace(next.codePointCount(0,next.length()),SystemClock.elapsedRealtime());if(!appending)pageStart=0;
        if(!finalPhrase&&!next.isEmpty()){
            int width=textWidth();
            StaticLayout current=StaticLayout.Builder.obtain(next,0,next.length(),subtitle.getPaint(),width).setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(true).build();
            // Streaming updates follow the latest readable lines instead of pinning the first page forever.
            pageStart=current.getLineStart(Math.max(0,current.getLineCount()-2));
        }
        subtitle.setAccessibilityLiveRegion(finalPhrase?View.ACCESSIBILITY_LIVE_REGION_POLITE:View.ACCESSIBILITY_LIVE_REGION_NONE);renderCaption();
        if(!next.isEmpty())main.postDelayed(expireCaption,Math.max(1,captionLifetime.delay(SystemClock.elapsedRealtime(),pageEnd<currentPhrase.length())));
    }
    private void renderCaption(){
        if(disposed)return;
        if(currentPhrase.isEmpty()){subtitle.setText("");layoutWindows();return;}
        if(pageStart>=currentPhrase.length())pageStart=0;
        int width=textWidth();String remaining=currentPhrase.substring(pageStart);
        StaticLayout text=StaticLayout.Builder.obtain(remaining,0,remaining.length(),subtitle.getPaint(),width).setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(true).build();
        int end=text.getLineEnd(Math.min(1,text.getLineCount()-1));pageEnd=pageStart+Math.max(1,end);
        subtitle.setText(currentPhrase.substring(pageStart,pageEnd).trim());layoutWindows();main.removeCallbacks(advancePage);
        if(pageEnd<currentPhrase.length())main.postDelayed(advancePage,Math.max(3000,Math.min(6500,(pageEnd-pageStart)*85L)));
    }
    private void advancePage(){if(disposed||pageEnd>=currentPhrase.length())return;pageStart=pageEnd;renderCaption();}
    private void expireCaption(){
        if(disposed)return;
        long delay=captionLifetime.delay(SystemClock.elapsedRealtime(),pageEnd<currentPhrase.length());
        if(delay>0){main.postDelayed(expireCaption,delay);return;}
        clearCaption();
    }
    private void updateControllerStatus(){
        if(disposed)return;
        String visible=preview?"Sample · not live":selfTest?"Checking audio":sessionStatus;
        if(!visible.contentEquals(controllerStatus.getText()))controllerStatus.setText(visible);
        if(Build.VERSION.SDK_INT>=30&&!visible.contentEquals(dot.getStateDescription()==null?"":dot.getStateDescription()))dot.setStateDescription(visible);
    }
    private void setControlsOpen(boolean open){
        if(disposed||controlsOpen==open)return;controlsOpen=open;selectingLanguage=false;panel.setVisibility(open?View.VISIBLE:View.GONE);
        controllerPosition.flags=WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL|WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH|WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN|(open?0:WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);
        dot.setContentDescription(open?"Close Veylo controls":"Open Veylo controls");
        if(open)controller.requestFocus();
        layoutWindows();armControls();
    }
    private void armControls(){main.removeCallbacks(hideControls);if(controlsOpen&&!selectingLanguage&&!touchExploration())main.postDelayed(hideControls,5000);}
    private boolean touchExploration(){AccessibilityManager manager=(AccessibilityManager)context.getSystemService(Context.ACCESSIBILITY_SERVICE);return manager!=null&&manager.isTouchExplorationEnabled();}
    private void bounds(){
        android.util.DisplayMetrics metrics=new android.util.DisplayMetrics();windows.getDefaultDisplay().getRealMetrics(metrics);screenWidth=metrics.widthPixels;screenHeight=metrics.heightPixels;
        safeLeft=safeRight=dp(8);safeTop=systemSize("status_bar_height");safeBottom=systemSize("navigation_bar_height");WindowInsets insets=controller.getRootWindowInsets();
        if(insets!=null){if(Build.VERSION.SDK_INT>=30){android.graphics.Insets bars=insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());safeLeft=Math.max(safeLeft,bars.left);safeRight=Math.max(safeRight,bars.right);safeTop=Math.max(safeTop,bars.top);safeBottom=Math.max(safeBottom,bars.bottom);}
            else if(insets.getDisplayCutout()!=null){safeLeft=Math.max(safeLeft,insets.getDisplayCutout().getSafeInsetLeft());safeRight=Math.max(safeRight,insets.getDisplayCutout().getSafeInsetRight());safeTop=Math.max(safeTop,insets.getDisplayCutout().getSafeInsetTop());safeBottom=Math.max(safeBottom,insets.getDisplayCutout().getSafeInsetBottom());}}
    }
    private int captionWidth(){return Math.max(dp(100),Math.min(screenWidth-safeLeft-safeRight-dp(32),screenWidth>screenHeight?dp(780):dp(500)));}
    /** Text area inside the caption box: window width minus the column and box padding, so pages stay two lines. */
    private int textWidth(){return Math.max(dp(100),captionWidth()-dp(8+2*CAPTION_PAD));}
    private int menuWidth(){return Math.min(dp(300),screenWidth-safeLeft-safeRight);}
    private int measureControllerHeight(){controller.measure(View.MeasureSpec.makeMeasureSpec(controlsOpen?menuWidth():dp(48),View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(screenHeight-safeTop-safeBottom,View.MeasureSpec.AT_MOST));return controller.getMeasuredHeight();}
    private void layoutWindows(){
        if(disposed)return;
        controlsScroll.maximum=Math.max(dp(48),screenHeight-safeTop-safeBottom-dp(48+48+48+36));controlsScroll.requestLayout();
        captionPosition.width=captionWidth();captionPosition.x=(screenWidth-captionPosition.width)/2;
        subtitle.setVisibility(captionsVisible?View.VISIBLE:View.GONE);
        subtitles.measure(View.MeasureSpec.makeMeasureSpec(captionPosition.width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(screenHeight-safeTop-safeBottom,View.MeasureSpec.AT_MOST));
        captionPosition.y=Math.max(safeTop,screenHeight-safeBottom-dp(bottomOffset)-subtitles.getMeasuredHeight());
        // Keep sample/check identity visible even when its translated subtitles are hidden.
        boolean visible=preview||selfTest||(captionsVisible&&!currentPhrase.isEmpty());subtitles.setVisibility(visible?View.VISIBLE:View.GONE);captionPosition.alpha=visible?.72f:0f;
        controllerPosition.width=controlsOpen?menuWidth():dp(48);
        if(!dragging)controllerPosition.x=dockRight?screenWidth-safeRight-controllerPosition.width:safeLeft;
        controllerPosition.y=controlsOpen?dotY+dp(48)-measureControllerHeight():dotY;clampController();if(!controlsOpen)dotY=controllerPosition.y;
        if(attached){if(lastCaptionX!=captionPosition.x||lastCaptionY!=captionPosition.y||lastCaptionWidth!=captionPosition.width||lastCaptionAlpha!=captionPosition.alpha){lastCaptionX=captionPosition.x;lastCaptionY=captionPosition.y;lastCaptionWidth=captionPosition.width;lastCaptionAlpha=captionPosition.alpha;windows.updateViewLayout(subtitles,captionPosition);}applyController();}
    }
    private void clampController(){controllerPosition.x=Math.max(safeLeft,Math.min(screenWidth-safeRight-controllerPosition.width,controllerPosition.x));int height=controlsOpen?measureControllerHeight():dp(48);controllerPosition.y=Math.max(safeTop,Math.min(screenHeight-safeBottom-height,controllerPosition.y));}
    private void applyController(){if(!attached)return;if(lastControllerX!=controllerPosition.x||lastControllerY!=controllerPosition.y||lastControllerWidth!=controllerPosition.width||lastControllerFlags!=controllerPosition.flags){lastControllerX=controllerPosition.x;lastControllerY=controllerPosition.y;lastControllerWidth=controllerPosition.width;lastControllerFlags=controllerPosition.flags;windows.updateViewLayout(controller,controllerPosition);}}
    private WindowManager.LayoutParams overlayPosition(int flags){WindowManager.LayoutParams params=new WindowManager.LayoutParams(-2,-2,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,flags|WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,PixelFormat.TRANSLUCENT);params.gravity=Gravity.TOP|Gravity.LEFT;params.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER;return params;}
    private LinearLayout column(){LinearLayout view=new LinearLayout(context);view.setOrientation(LinearLayout.VERTICAL);return view;}
    private LinearLayout row(){LinearLayout view=new LinearLayout(context);view.setGravity(Gravity.CENTER_VERTICAL);return view;}
    private TextView label(String value,int size,boolean bold){TextView view=new TextView(context);view.setText(value);view.setTextColor(ink);view.setTextSize(size);view.setPadding(0,dp(3),0,dp(3));if(bold)view.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));return view;}
    private Button button(String value,String description){Button button=new Button(context);button.setText(value);button.setAllCaps(false);button.setTextColor(ink);button.setPadding(dp(4),0,dp(4),0);button.setMinWidth(dp(48));button.setMinimumWidth(dp(48));button.setMinHeight(dp(48));button.setMinimumHeight(dp(48));button.setContentDescription(description);button.setBackground(shape(Color.rgb(38,47,41),12,false));return button;}
    /** On: green knob on a green track. Off: grey knob on a dark track. Only the knob was tinted, so on and off looked alike. */
    private void tintSwitch(Switch toggle){
        int[][] states={{android.R.attr.state_checked},{}};
        toggle.setThumbTintList(new ColorStateList(states,new int[]{accent,Color.rgb(150,160,154)}));
        toggle.setTrackTintList(new ColorStateList(states,new int[]{Color.argb(150,Color.red(accent),Color.green(accent),Color.blue(accent)),Color.rgb(64,74,68)}));
    }
    private GradientDrawable shape(int color,int radius,boolean border){GradientDrawable drawable=new GradientDrawable();drawable.setColor(color);drawable.setCornerRadius(dp(radius));if(border)drawable.setStroke(dp(1),Color.rgb(59,76,65));return drawable;}
    private TextWatcher watcher(Runnable changed){return new TextWatcher(){public void beforeTextChanged(CharSequence value,int start,int count,int after){}public void onTextChanged(CharSequence value,int start,int before,int count){changed.run();}public void afterTextChanged(Editable value){}};}
    private int systemSize(String name){int id=context.getResources().getIdentifier(name,"dimen","android");return id==0?0:context.getResources().getDimensionPixelSize(id);}
    private int dp(int value){return(int)(value*context.getResources().getDisplayMetrics().density+.5f);}
    private final class ControllerLayout extends LinearLayout {
        ControllerLayout(){super(IslandOverlay.this.context);}
        @Override public boolean dispatchTouchEvent(MotionEvent event){if(event.getActionMasked()==MotionEvent.ACTION_DOWN)main.removeCallbacks(hideControls);boolean result=super.dispatchTouchEvent(event);if(event.getActionMasked()==MotionEvent.ACTION_UP||event.getActionMasked()==MotionEvent.ACTION_CANCEL)armControls();return result;}
        @Override public boolean dispatchKeyEvent(KeyEvent event){if(event.getAction()==KeyEvent.ACTION_DOWN)armControls();return super.dispatchKeyEvent(event);}
    }
    private static final class BoundedScrollView extends ScrollView {
        int maximum=Integer.MAX_VALUE;
        BoundedScrollView(Context context){super(context);}
        @Override protected void onMeasure(int width,int height){super.onMeasure(width,View.MeasureSpec.makeMeasureSpec(maximum,View.MeasureSpec.AT_MOST));}
    }
}

