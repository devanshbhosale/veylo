package dev.aika.match;

/** Volume lease rules run without mutating any computer or phone audio setting. */
public final class OriginalAudioIsolationTest {
    public static void main(String[] args) {
        OriginalAudioIsolation.Lease normal=new OriginalAudioIsolation.Lease(8,15,false);
        assert !normal.shouldRestore(0,true) : "Never mute/restore without a durable original-volume journal";
        assert normal.arm(true);
        assert normal.shouldRestore(0,true) && normal.originalVolume==8 : "Restore while our mute is still applied";
        assert normal.shouldRestore(0,false) : "Restore journals from older builds that silenced media with volume 0";
        assert !normal.shouldRestore(4,false) : "Preserve a user's later unmute or volume choice";
        normal.finish();
        assert !normal.shouldRestore(0,true) && !normal.arm(true) : "A retired lease cannot control a later session";

        OriginalAudioIsolation.Lease failedJournal=new OriginalAudioIsolation.Lease(6,15,false);
        assert !failedJournal.arm(false) && !failedJournal.shouldRestore(0,true) : "Failed journaling authorizes no volume change";

        OriginalAudioIsolation.Lease partialFailure=new OriginalAudioIsolation.Lease(7,15,false);
        partialFailure.arm(true);
        assert partialFailure.shouldRestore(0,true) : "A post-mute failure can roll back the applied mute";
        assert !partialFailure.shouldRestore(7,false) : "No extra write if a failed mute changed nothing";

        OriginalAudioIsolation.Lease preMuted=new OriginalAudioIsolation.Lease(5,15,true);
        preMuted.arm(true);assert preMuted.shouldRestore(0,true) && preMuted.originallyMuted;
        OriginalAudioIsolation.Lease preZero=new OriginalAudioIsolation.Lease(0,15,true);
        preZero.arm(true);assert preZero.shouldRestore(0,true) && preZero.originalVolume==0 : "Never invent a louder recovery volume";
        boolean rejected=false;try{new OriginalAudioIsolation.Lease(16,15,false);}catch(IllegalArgumentException expected){rejected=true;}
        assert rejected;
        System.out.println("Original audio isolation: durable ownership, mute-flag restore, legacy volume-0 restore, user override, partial rollback and pre-muted recovery rules pass.");
    }
}
