package dev.aika.match;

import java.util.Locale;

/** Deliberately small demo allowlist, matched to the server's verified session languages. */
final class DemoLanguages {
    static final String[] CODES={"mr","hi","ta"};
    static final String[] NAMES={"मराठी · Marathi","हिन्दी · Hindi","தமிழ் · Tamil"};
    static String require(String code){for(String item:CODES)if(item.equals(code))return item;throw new IllegalArgumentException("Unsupported demo language");}
    static Locale locale(String code){return new Locale(require(code),"IN");}
    static String name(String code){for(int i=0;i<CODES.length;i++)if(CODES[i].equals(code))return NAMES[i];return NAMES[0];}
    static String preview(String code,int index){
        if("hi".equals(code))return new String[]{"गेंदबाज़ गेंद डालने के लिए दौड़ता हुआ आता है।","ऑफ स्टंप के बाहर फुल लेंथ की गेंद।","बल्लेबाज़ ने कवर्स की ओर ड्राइव खेली।","चौका!","शानदार शॉट!","कप्तान ने एक फील्डर को बाउंड्री पर भेजा।","अब अगली गेंद।","इस बार धीमी गेंद।","बल्लेबाज़ ने एक रन लिया।","दर्शक इस मुकाबले का आनंद ले रहे हैं।"}[index];
        if("ta".equals(code))return new String[]{"பந்து வீச்சாளர் ஓடி வருகிறார்.","ஆஃப் ஸ்டம்புக்கு வெளியே முழு நீளப் பந்து.","பேட்ஸ்மேன் கவர்ஸ் திசையில் டிரைவ் ஆடுகிறார்.","நான்கு ரன்கள்!","அருமையான ஷாட்!","கேப்டன் ஒரு ஃபீல்டரை எல்லைக் கோட்டுக்கு அனுப்புகிறார்.","இதோ அடுத்த பந்து.","இந்த முறை மெதுவான பந்து.","பேட்ஸ்மேன் ஒரு ரன் எடுத்தார்.","ரசிகர்கள் இந்தப் போட்டியை ரசிக்கிறார்கள்."}[index];
        return null;
    }
}
