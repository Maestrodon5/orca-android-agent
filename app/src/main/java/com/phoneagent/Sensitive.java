package com.phoneagent;

import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * What counts as sensitive. When a field like this is on screen, Orca hides it from the brain and the screenshots,
 * never types into it, and hands the keyboard to the user ("Orca isn't viewing this").
 * Users can turn categories off and add their own words in Settings → Privacy → Sensitive info.
 */
public final class Sensitive {
    private Sensitive() { }

    public static final class Category {
        public final String key, name, examples;
        final String[] words;
        Category(String key, String name, String examples, String... words) { this.key = key; this.name = name; this.examples = examples; this.words = words; }
    }

    public static final Category[] CATEGORIES = {
            new Category("passwords", "Passwords", "Password, passcode, passphrase",
                    "password", "passcode", "passphrase", "pass word", "የይለፍ ቃል", "ፓስወርድ"),
            new Category("pins", "PINs", "PIN, security PIN, wallet PIN",
                    "pin", "pin code", "ፒን", "mpin", "m-pin"),
            new Category("codes", "One-time codes", "OTP, verification or 2FA codes",
                    "otp", "one-time", "one time code", "verification code", "security code", "confirmation code",
                    "sms code", "2fa", "two-factor", "authenticator code", "auth code", "ማረጋገጫ ኮድ"),
            new Category("cards", "Card & bank numbers", "Card number, CVV, expiry, account number",
                    "card number", "cvv", "cvc", "cvv2", "expiry", "expiration", "exp date", "iban", "account number", "routing number"),
            new Category("ids", "ID numbers", "National ID, passport, Fayda, SSN",
                    "national id", "id number", "passport number", "fayda", "ssn", "social security", "tax id", "tin number"),
    };

    static boolean on(Prefs p, Category c) { return p.b("sens_" + c.key, true); }

    public static List<String> customWords(Prefs p) {
        List<String> out = new ArrayList<>();
        for (String w : p.s("sens_custom", "").split("\n")) { w = w.trim().toLowerCase(Locale.ROOT); if (w.length() >= 2) out.add(w); }
        return out;
    }

    /**
     * The sensitive category of an input field, or null. Looks at the password flag, the hint, the description,
     * the developer's view id and (when empty) the text — never at what the user already typed.
     */
    public static String fieldCategory(Prefs p, AccessibilityNodeInfo n) {
        if (n == null || !n.isEditable()) return null;
        if (n.isPassword() && (on(p, CATEGORIES[0]) || p.passwordGuard())) return "password";
        StringBuilder sb = new StringBuilder();
        if (n.getHintText() != null) sb.append(n.getHintText()).append(' ');
        if (n.getContentDescription() != null) sb.append(n.getContentDescription()).append(' ');
        if (n.getViewIdResourceName() != null) sb.append(n.getViewIdResourceName().replace('_', ' ').replace('/', ' ')).append(' ');
        if (n.getPaneTitle() != null) sb.append(n.getPaneTitle()).append(' ');
        AccessibilityNodeInfo labeled = n.getLabeledBy();
        if (labeled != null && labeled.getText() != null) sb.append(labeled.getText()).append(' ');
        return textCategory(p, sb.toString());
    }

    /** Sensitive category mentioned in a piece of text ("Enter your PIN"), or null. */
    public static String textCategory(Prefs p, String text) {
        if (text == null || text.isEmpty()) return null;
        String t = " " + text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ") + " ";
        for (Category c : CATEGORIES) {
            if (!on(p, c)) continue;
            for (String w : c.words) if (contains(t, w)) return c.name.toLowerCase(Locale.ROOT).replaceAll("s$", "").replace("one-time code", "one-time code");
        }
        for (String w : customWords(p)) if (contains(t, w)) return w;
        return null;
    }

    private static boolean contains(String haystack, String word) {
        String w = " " + word.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim() + " ";
        return haystack.contains(w);
    }

    /** "Enter PIN", "Type your password", "Verification code" — a screen asking for something sensitive. */
    private static final Pattern ASKING = Pattern.compile("(?i)\\b(enter|type|input|provide|confirm|create|set|re-?enter)\\b.{0,24}");

    public static String screenAsks(Prefs p, String visibleText) {
        if (visibleText == null) return null;
        java.util.regex.Matcher m = ASKING.matcher(visibleText);
        while (m.find()) {
            String c = textCategory(p, visibleText.substring(m.start(), Math.min(visibleText.length(), m.end() + 30)));
            if (c != null) return c;
        }
        return null;
    }
}
