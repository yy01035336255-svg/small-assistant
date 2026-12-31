package com.smallassistant.app;

import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Turns an Arabic sentence into concrete phone actions and reports each step back.
 * Everything common runs offline; the optional model is only used when the
 * sentence does not match the local command base.
 */
public class CommandEngine {

    public interface Callback {
        void onResult(String text);
    }

    private static class Step {
        final String action;
        final String arg;

        Step(String action, String arg) {
            this.action = action;
            this.arg = arg;
        }
    }

    private static final String[] OPEN_WORDS = {"افتح", "خش", "ادخل", "روح", "شغل", "open", "launch"};
    private static final String[] CLICK_WORDS = {"دوس", "اضغط", "انقر", "كليك", "click", "tap"};
    private static final String[] TYPE_WORDS = {"اكتب", "اكتبلي", "حط", "type"};
    private static final String[] FILLERS = {"لي", "لى", "على", "الي", "في", "تطبيق", "برنامج",
            "ابليكيشن", "فضلك", "لو", "سمحت", "من", "زر", "الزرار", "خانة", "خانه"};

    private final Context context;
    private final SettingsStore settings;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    public CommandEngine(Context context) {
        this.context = context.getApplicationContext();
        this.settings = new SettingsStore(this.context);
    }

    /** Runs off the main thread: scanning apps and walking the screen tree is slow. */
    public void execute(String raw, Callback callback) {
        worker.execute(() -> executeBlocking(raw, callback));
    }

    private void reply(Callback callback, String text) {
        mainHandler.post(() -> callback.onResult(text));
    }

    private void executeBlocking(String raw, Callback callback) {
        String text = raw == null ? "" : raw.trim();
        if (text.isEmpty()) {
            reply(callback, "اكتب أمر الأول.");
            return;
        }
        if (LockState.isLocked(context)) {
            reply(callback, LockState.lockedMessage());
            return;
        }
        List<Step> steps = parseLocally(text);
        if (steps != null && !steps.isEmpty()) {
            runSteps(steps, 0, new ArrayList<>(), callback);
            return;
        }
        if (settings.hasKey()) {
            askModel(text, callback);
            return;
        }
        reply(callback, "مش فاهم الأمر ده.\nجرب: افتح تيك توك · دوس على تسجيل الدخول · اكتب اسمك · ارجع · انزل · صور · اقرا الشاشة");
    }

    // ------------------------------------------------------------ parsing

    private List<Step> parseLocally(String text) {
        String[] parts = text.split("(?:\\s+ثم\\s+|\\s+و\\s+|\\s*،\\s*|\\s*,\\s*|\\n+)");
        List<Step> steps = new ArrayList<>();
        for (String part : parts) {
            if (part.trim().isEmpty()) {
                continue;
            }
            Step step = parseOne(part);
            if (step == null) {
                return null;
            }
            steps.add(step);
        }
        return steps;
    }

    private Step parseOne(String part) {
        String t = TextUtil.normalize(part);
        if (t.isEmpty()) {
            return null;
        }
        if (t.equals("ارجع") || t.equals("رجوع") || t.equals("back") || t.startsWith("ارجع ")) {
            return new Step("back", "");
        }
        if (t.equals("هوم") || t.equals("الرئيسيه") || t.contains("الشاشه الرئيسيه") || t.contains("الهوم")) {
            return new Step("home", "");
        }
        if (t.equals("مساعده") || t.equals("الاوامر") || t.equals("help") || t.equals("ايه اللي تعرفه")) {
            return new Step("help", "");
        }
        if (t.contains("صور") || t.contains("التقط") || t.contains("خد صوره") || t.contains("photo")) {
            boolean front = t.contains("امامي") || t.contains("سيلفي") || t.contains("front");
            return new Step("photo", front ? "front" : "back");
        }
        if (t.contains("كاميرا") && (t.contains("خلفي") || t.contains("ورا") || t.contains("امامي") || t.contains("سيلفي"))) {
            boolean front = t.contains("امامي") || t.contains("سيلفي");
            return new Step("lens", front ? "front" : "back");
        }
        if (t.contains("انزل") || t.contains("نزل لتحت") || t.contains("سكرول تحت") || t.contains("scroll down")) {
            return new Step("scroll_down", "");
        }
        if (t.contains("اطلع") || t.contains("طلع لفوق") || t.contains("سكرول فوق") || t.contains("scroll up")) {
            return new Step("scroll_up", "");
        }
        if (t.contains("اقرا الشاشه") || t.contains("شوف الشاشه") || t.contains("ايه علي الشاشه") || t.contains("read screen")) {
            return new Step("read", "");
        }
        for (String word : TYPE_WORDS) {
            if (startsWithWord(t, word)) {
                String arg = stripFillers(t.substring(word.length()).trim());
                if (!arg.isEmpty()) {
                    return new Step("type", arg);
                }
            }
        }
        for (String word : CLICK_WORDS) {
            if (startsWithWord(t, word)) {
                String arg = stripFillers(t.substring(word.length()).trim());
                if (!arg.isEmpty()) {
                    return new Step("click", arg);
                }
            }
        }
        for (String word : OPEN_WORDS) {
            if (startsWithWord(t, word)) {
                String arg = stripFillers(t.substring(word.length()).trim());
                if (!arg.isEmpty()) {
                    return new Step("open", arg);
                }
            }
        }
        return null;
    }

    private static boolean startsWithWord(String text, String word) {
        return text.equals(word) || text.startsWith(word + " ");
    }

    private static String stripFillers(String value) {
        String t = value.trim();
        boolean changed = true;
        while (changed && !t.isEmpty()) {
            changed = false;
            for (String filler : FILLERS) {
                if (t.equals(filler)) {
                    return "";
                }
                if (t.startsWith(filler + " ")) {
                    t = t.substring(filler.length()).trim();
                    changed = true;
                }
            }
        }
        return t;
    }

    private String aliasFor(String app) {
        String t = TextUtil.normalize(app);
        if (t.contains("كاميرا")) {
            return "camera";
        }
        if (t.contains("واتس")) {
            return "whatsapp";
        }
        if (t.contains("تيك") || t.contains("توك")) {
            return "tiktok";
        }
        if (t.contains("يوتيوب")) {
            return "youtube";
        }
        if (t.contains("فيسبوك") || t.contains("فيس")) {
            return "facebook";
        }
        if (t.contains("انستجرام") || t.contains("انستقرام") || t.contains("انستا")) {
            return "instagram";
        }
        if (t.contains("تليجرام") || t.contains("تلجرام")) {
            return "telegram";
        }
        if (t.contains("جيميل") || t.contains("ايميل")) {
            return "gmail";
        }
        if (t.contains("اعداد")) {
            return "settings";
        }
        if (t.contains("رسايل") || t.contains("الرسائل")) {
            return "messages";
        }
        if (t.contains("هاتف") || t.contains("تليفون") || t.contains("اتصال")) {
            return "phone";
        }
        if (t.contains("معرض") || t.contains("صور")) {
            return "photos";
        }
        if (t.contains("كروم")) {
            return "chrome";
        }
        return null;
    }

    // ---------------------------------------------------------- execution

    private void runSteps(List<Step> steps, int index, List<String> lines, Callback callback) {
        if (index >= steps.size()) {
            reply(callback, String.join("\n", lines));
            return;
        }
        Step step = steps.get(index);
        if (LockState.isLocked(context)) {
            lines.add(LockState.lockedMessage());
            reply(callback, String.join("\n", lines));
            return;
        }
        if (needsAccessibility(step) && !AssistantAccessibilityService.isReady()) {
            lines.add("صلاحية الوصول مقفولة. افتح التطبيق وفعّلها الأول.");
            reply(callback, String.join("\n", lines));
            return;
        }
        String line;
        switch (step.action) {
            case "open": {
                AssistantAccessibilityService service = AssistantAccessibilityService.get();
                String result = service.openApp(step.arg);
                if (result.startsWith("مفيش تطبيق")) {
                    String alias = aliasFor(step.arg);
                    if (alias != null) {
                        result = service.openApp(alias);
                    }
                }
                line = result;
                break;
            }
            case "click":
                line = AssistantAccessibilityService.get().clickByText(step.arg);
                break;
            case "type":
                line = AssistantAccessibilityService.get().typeText(step.arg);
                break;
            case "back":
                line = AssistantAccessibilityService.get().pressBack();
                break;
            case "home":
                line = AssistantAccessibilityService.get().pressHome();
                break;
            case "scroll_down":
                line = AssistantAccessibilityService.get().scroll(true);
                break;
            case "scroll_up":
                line = AssistantAccessibilityService.get().scroll(false);
                break;
            case "read":
                line = AssistantAccessibilityService.get().readScreen();
                break;
            case "lens":
                settings.setFrontCamera("front".equals(step.arg));
                line = "front".equals(step.arg) ? "الكاميرا الأمامية جاهزة." : "الكاميرا الخلفية جاهزة.";
                break;
            case "photo":
                settings.setFrontCamera("front".equals(step.arg));
                openCamera("front".equals(step.arg));
                lines.add("بفتح الكاميرا وأصوّر.");
                reply(callback, String.join("\n", lines));
                return;
            case "say":
                line = step.arg;
                break;
            case "help":
                line = "الأوامر: افتح [تطبيق] · دوس على [نص] · اكتب [نص] · ارجع · انزل · اطلع · صور · "
                        + "الكاميرا الأمامية/الخلفية · اقرا الشاشة · الرئيسية";
                break;
            default:
                line = "أمر مش معروف: " + step.action;
                break;
        }
        if (line != null && !line.isEmpty()) {
            lines.add(line);
        }
        try {
            Thread.sleep(500);
        } catch (InterruptedException ignored) {
        }
        runSteps(steps, index + 1, lines, callback);
    }

    private boolean needsAccessibility(Step step) {
        switch (step.action) {
            case "open":
            case "click":
            case "type":
            case "back":
            case "home":
            case "scroll_down":
            case "scroll_up":
            case "read":
                return true;
            default:
                return false;
        }
    }

    private void openCamera(boolean front) {
        Intent intent = new Intent(context, CameraActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.putExtra(CameraActivity.EXTRA_LENS, front ? "front" : "back");
        intent.putExtra(CameraActivity.EXTRA_AUTO, true);
        try {
            context.startActivity(intent);
        } catch (Exception ignored) {
        }
    }

    // ------------------------------------------------------- model fallback

    private void askModel(String command, Callback callback) {
        String screen = "";
        if (AssistantAccessibilityService.isReady()) {
            try {
                screen = AssistantAccessibilityService.get().readScreen();
            } catch (Exception ignored) {
            }
        }
        String prompt = "الأمر: " + command + "\n" + TextUtil.shorten(screen, 700);
        LlmClient.ask(settings, prompt, new LlmClient.Callback() {
            @Override
            public void onText(String text) {
                List<Step> steps = parseModelSteps(text);
                if (steps.isEmpty()) {
                    reply(callback, "مش فاهم الأمر ده. جرب صيغة أبسط.");
                    return;
                }
                runSteps(steps, 0, new ArrayList<>(), callback);
            }

            @Override
            public void onError(String message) {
                reply(callback, message);
            }
        });
    }

    private List<Step> parseModelSteps(String content) {
        List<Step> steps = new ArrayList<>();
        if (content == null) {
            return steps;
        }
        int start = content.indexOf('[');
        int end = content.lastIndexOf(']');
        if (start < 0 || end <= start) {
            return steps;
        }
        try {
            JSONArray array = new JSONArray(content.substring(start, end + 1));
            for (int i = 0; i < array.length() && i < 8; i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) {
                    continue;
                }
                String action = item.optString("action", "").trim();
                String arg = item.optString("arg", "").trim();
                if (!action.isEmpty()) {
                    steps.add(new Step(action, arg));
                }
            }
        } catch (Exception ignored) {
        }
        return steps;
    }
}
