package ru.stormcage.syllaba;

import android.app.Activity;
import android.app.KeyguardManager;
import android.app.SearchManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.Signature;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** One recipient chosen in the foreground. No query text or Activity is retained. */
@SuppressWarnings("deprecation") // Legacy PackageManager overloads also work on API 26.
final class VoiceSearchTarget {
    private static final int MAX_QUERY = 12000; // Same budget as a confirmed speech result.
    private final ComponentName component;
    private final String label;
    private final int uid;
    private final long installed, updated;
    private final Signature[] signatures;
    private final Platform platform;
    private boolean attempted;

    static class Platform {
        List<ResolveInfo> query(Context c, Intent intent) {
            return c.getPackageManager().queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY);
        }
        PackageInfo info(Context c, String pkg) throws PackageManager.NameNotFoundException {
            return c.getPackageManager().getPackageInfo(pkg, PackageManager.GET_SIGNATURES);
        }
        boolean unlocked(Context c) {
            KeyguardManager keyguard = c.getSystemService(KeyguardManager.class);
            return keyguard != null && !keyguard.isKeyguardLocked() && !keyguard.isDeviceLocked();
        }
    }

    private VoiceSearchTarget(ActivityInfo activity, PackageInfo info, String label, Platform platform) {
        component = new ComponentName(activity.packageName, activity.name);
        this.label = label;
        this.platform = platform;
        uid = activity.applicationInfo.uid;
        installed = info.firstInstallTime;
        updated = info.lastUpdateTime;
        signatures = info.signatures.clone();
    }

    String recipient() { return component.getPackageName(); }
    String label() { return label; }

    private static boolean accessible(Context c, ActivityInfo activity) {
        if (activity == null || !activity.enabled || !activity.exported
                || activity.name == null || activity.name.isEmpty()) return false;
        String pkg = activity.packageName;
        ApplicationInfo app = activity.applicationInfo;
        return Policy.valid(pkg) && !pkg.equals(c.getPackageName()) && !"android".equals(pkg)
            && app != null && pkg.equals(app.packageName) && app.enabled
            && (app.flags & ApplicationInfo.FLAG_SUSPENDED) == 0
            && (activity.permission == null || activity.permission.isEmpty()
                || c.checkSelfPermission(activity.permission) == PackageManager.PERMISSION_GRANTED);
    }

    private static boolean matchesApp(ActivityInfo activity, PackageInfo info) {
        return info != null && activity.packageName.equals(info.packageName)
            && info.applicationInfo != null && activity.applicationInfo.uid == info.applicationInfo.uid
            && info.signatures != null && info.signatures.length > 0;
    }

    static List<VoiceSearchTarget> available(Context c) {
        return available(c, new Platform());
    }

    static List<VoiceSearchTarget> available(Context c, Platform platform) {
        List<VoiceSearchTarget> choices = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        List<ResolveInfo> matches;
        try {
            matches = platform.query(c, new Intent(Intent.ACTION_WEB_SEARCH));
        } catch (RuntimeException unavailable) {
            return choices;
        }
        // Keep the highest ranked accessible handler for each app. Never fall back to ACTION_VIEW.
        for (ResolveInfo match : matches) {
            try {
                ActivityInfo activity = match.activityInfo;
                if (!accessible(c, activity) || seen.contains(activity.packageName)) continue;
                String pkg = activity.packageName;
                PackageInfo info = platform.info(c, pkg);
                if (!matchesApp(activity, info)) continue;
                String label = info.applicationInfo.loadLabel(c.getPackageManager()).toString()
                    .replaceAll("[\\p{Cc}\\p{Cf}\\p{Z}]+", " ").trim();
                if (label.codePointCount(0, label.length()) > 64)
                    label = label.substring(0, label.offsetByCodePoints(0, 64)) + "…";
                choices.add(new VoiceSearchTarget(activity, info, label.isEmpty() ? pkg : label, platform));
                seen.add(pkg);
            } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
                // Packages may disappear while the list is being populated.
            }
        }
        choices.sort(Comparator.comparing(VoiceSearchTarget::label, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(VoiceSearchTarget::recipient));
        return choices;
    }

    private String refusal(Context c) {
        try {
            Policy policy = Policy.forApp(c, recipient());
            if (!policy.share || policy.copyOnly || Policy.oncePending(c))
                return "Настройки приватности запрещают отправку запроса этому приложению.";
            // An explicit intent alone would also resolve an activity that dropped its search filter.
            Intent search = new Intent(Intent.ACTION_WEB_SEARCH).setPackage(recipient());
            for (ResolveInfo match : platform.query(c, search)) {
                ActivityInfo activity = match.activityInfo;
                if (!accessible(c, activity) || !recipient().equals(activity.packageName)
                        || !component.getClassName().equals(activity.name)
                        || uid != activity.applicationInfo.uid) continue;
                PackageInfo info = platform.info(c, recipient());
                if (!matchesApp(activity, info) || installed != info.firstInstallTime
                        || updated != info.lastUpdateTime || !Arrays.equals(signatures, info.signatures)) break;
                return platform.unlocked(c) ? "" : "Разблокируйте экран перед поиском.";
            }
        } catch (PackageManager.NameNotFoundException | RuntimeException unavailable) {
            // Fail closed on package changes and failed system checks.
        }
        return "Приложение для поиска изменилось или недоступно. Выберите приложение заново.";
    }

    synchronized boolean allowed(Context c) {
        return !attempted && refusal(c).isEmpty();
    }

    synchronized String send(Activity activity, String text) {
        if (attempted) return "Для нового запроса выберите приложение заново.";
        if (activity.isFinishing() || activity.isDestroyed()) return "Поиск отменён.";
        if (text != null && text.length() > MAX_QUERY) return "Сократите запрос до 12 000 знаков.";
        if (text == null || text.trim().isEmpty()) return "Введите текст запроса.";
        String reason = refusal(activity);
        if (!reason.isEmpty()) return reason;
        try {
            attempted = true;
            activity.startActivity(new Intent(Intent.ACTION_WEB_SEARCH).setComponent(component)
                .putExtra(SearchManager.QUERY, text));
            return "";
        } catch (RuntimeException unavailable) {
            return "Не удалось открыть приложение для поиска. Текст остался на экране.";
        }
    }
}
