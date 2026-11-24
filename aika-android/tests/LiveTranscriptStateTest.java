package dev.aika.match;

public final class LiveTranscriptStateTest {
    private static LiveTranscriptState.Update event(LiveTranscriptState state,String en,boolean enDone,String out,boolean outDone,boolean end,long now){
        return state.update(en,enDone,out,outDone,end,false,false,false,now);
    }
    public static void main(String[] args){
        LiveTranscriptState state=new LiveTranscriptState();
        assert event(state,"Four runs.",true,"चार ",false,false,0).translated.equals("चार ");
        assert event(state,null,false,"धावा.",true,false,100).complete;
        assert event(state,"A single.",true,null,false,false,200).translated.isEmpty() : "New English must not refresh an old translation";
        LiveTranscriptState.Update next=event(state,null,false,"एक धाव.",true,false,300);
        assert next.translated.equals("एक धाव.") : "finished closes an output phrase even without turnComplete";
        assert next.english.equals("A single.") : "Input and output completion are independent";
        assert event(state,null,false,null,false,true,400)==null : "Repeated completion must not replay the previous caption";
        assert event(state,null,false,"Next ",false,false,500).translated.equals("Next ");
        assert event(state,null,false,"Next ball.",false,false,600).translated.equals("Next ball.") : "Cumulative provider updates must not duplicate text";
        assert event(state,null,false,"Fresh after pause.",false,false,6000).translated.equals("Fresh after pause.") : "An incomplete old phrase must not reappear after a pause";
        assert state.update(null,false,null,false,false,true,false,false,6100).complete;
        assert event(state,null,false,"Resumed.",false,false,6200).translated.equals("Resumed.");
        assert state.update(null,false,null,false,false,false,false,true,6300).translated.isEmpty();
        assert event(state,null,false,"After interruption.",false,false,6400).translated.equals("After interruption.");
        assert state.update("New source.",false,"New same-event caption.",false,false,false,false,true,6500).translated.equals("New same-event caption.") : "An interruption must not discard a replacement transcript in the same event";
        state.clear();
        for(int i=0;i<20;i++)assert !state.audioWithoutFreshText(100+i*200);
        assert state.audioWithoutFreshText(4300) : "Continued speech without resumed captions gets a diagnostic, not fabricated text";
        assert !state.audioWithoutFreshText(4500) : "Do not repeat the diagnostic on every audio frame";
        state.clear();
        event(state,null,false,"Recent caption.",false,false,1000);
        assert !state.audioWithoutFreshText(1500);
        assert !state.audioWithoutFreshText(5400) : "A new audio window gets its own grace";
        state.clear();StringBuilder longPhrase=new StringBuilder();for(int i=0;i<2100;i++)longPhrase.append("\uD83D\uDE42");
        String bounded=event(state,null,false,longPhrase.toString(),false,false,0).translated;
        assert bounded.codePointCount(0,bounded.length())==1600 : "Provider turns stay bounded without splitting Unicode characters";
        CaptionLifetime lifetime=new CaptionLifetime();
        lifetime.replace(8,1000);lifetime.speaking(true,1100);lifetime.speaking(false,1300);
        assert lifetime.delay(3300,false)==2200 : "Short output gaps must not expire a new caption after only two seconds";
        assert lifetime.delay(5500,false)==0;
        lifetime.replace(10,6000);lifetime.speaking(true,6200);
        assert lifetime.delay(20000,false)>0 : "Current audible speech keeps its current caption readable";
        lifetime.speaking(false,21000);assert lifetime.delay(22000,false)==1000;
        lifetime.clear();assert lifetime.delay(22000,false)==0 : "Stop/clear must retire caption retention";
        System.out.println("Live captions: independent phrase completion, pause/resume, cumulative text, interruption, missing-text diagnostics and readability expiry pass.");
    }
}
