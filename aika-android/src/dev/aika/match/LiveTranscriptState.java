package dev.aika.match;

/** Independent, bounded current phrases. Input/output transcript events have no shared ordering guarantee. */
final class LiveTranscriptState {
    private static final long PHRASE_GAP_MS=4500,AUDIO_GAP_MS=2000,CAPTION_GRACE_MS=4000;
    private final Channel source=new Channel(),target=new Channel();
    private long lastAudioAt=-1,audioWindowAt=-1;
    private boolean warnedMissingText;

    static final class Update {
        final String english,translated;
        final boolean complete;
        Update(String english,String translated,boolean complete){this.english=english;this.translated=translated;this.complete=complete;}
    }

    Update update(String english,boolean inputFinished,String translated,boolean outputFinished,
                  boolean generationComplete,boolean waitingForInput,boolean turnComplete,boolean interrupted,long now) {
        if(interrupted)clear();
        boolean inputChanged=source.accept(english,inputFinished,now);
        boolean outputChanged=target.accept(translated,outputFinished,now);
        boolean boundary=generationComplete||waitingForInput||turnComplete;
        boolean completed=target.finish(boundary);
        if(turnComplete||waitingForInput)source.finish(true);
        if(outputChanged||completed){
            warnedMissingText=false;
            return new Update(source.text,target.text,target.finished);
        }
        // Input-only updates can update English without refreshing an old translated caption's expiry.
        return inputChanged?new Update(source.text,"",false):interrupted?new Update("","",true):null;
    }

    boolean audioWithoutFreshText(long now) {
        if(lastAudioAt<0||now-lastAudioAt>=AUDIO_GAP_MS){audioWindowAt=now;warnedMissingText=false;}
        lastAudioAt=now;
        if(!warnedMissingText&&now-audioWindowAt>=CAPTION_GRACE_MS&&(target.lastTextAt<0||target.lastTextAt<audioWindowAt-1500)){
            warnedMissingText=true;return true;
        }
        return false;
    }

    void clear(){source.clear();target.clear();lastAudioAt=audioWindowAt=-1;warnedMissingText=false;}

    private static final class Channel {
        String text="";long lastTextAt=-1;boolean finished;
        boolean accept(String fragment,boolean done,long now){
            boolean changed=false;
            if(fragment!=null&&!fragment.isEmpty()){
                // ponytail: retire an unfinished phrase after a long text gap; use provider phrase IDs if exposed later.
                if(finished||(lastTextAt>=0&&now-lastTextAt>=PHRASE_GAP_MS)){text="";finished=false;}
                String next=!text.isEmpty()&&fragment.startsWith(text)?fragment:text+fragment;
                // ponytail: retain only the current phrase, never a session transcript or unbounded provider turn.
                if(next.codePointCount(0,next.length())>2000){
                    int start=next.offsetByCodePoints(0,next.codePointCount(0,next.length())-1600);
                    next=next.substring(start).trim();
                }
                changed=!next.equals(text);text=next;lastTextAt=now;
            }
            if(done&&!finished){finished=true;changed|=!text.isEmpty();}
            return changed;
        }
        boolean finish(boolean done){if(!done||finished)return false;finished=true;return !text.isEmpty();}
        void clear(){text="";lastTextAt=-1;finished=false;}
    }
}
