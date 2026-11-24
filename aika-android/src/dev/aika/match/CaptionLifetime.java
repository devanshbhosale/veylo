package dev.aika.match;

/** Current-caption readability time; transient audio gaps never shorten the text's minimum hold. */
final class CaptionLifetime {
    private long changedAt=-1,readUntil=-1,audioEndedAt=-1;
    private boolean speaking;
    void replace(int codePoints,long now){changedAt=now;readUntil=now+Math.max(4500,Math.min(12000,codePoints*85L));}
    void speaking(boolean value,long now){speaking=value;if(!value)audioEndedAt=now;}
    long delay(long now,boolean unreadPages){
        if(changedAt<0)return 0;
        if(speaking)return 2000;
        long until=Math.max(readUntil,audioEndedAt<0?0:audioEndedAt+2000);
        if(unreadPages&&now-changedAt<18000)until=Math.max(until,now+2000);
        return Math.max(0,until-now);
    }
    void clear(){changedAt=readUntil=audioEndedAt=-1;}
}
