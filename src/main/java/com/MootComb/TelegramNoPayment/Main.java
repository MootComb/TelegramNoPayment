package com.MootComb.TelegramNoPayment;

import android.os.Bundle;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

public class Main extends XposedModule {

    // debug logging
    private static final boolean DEBUG = false;

    // master switch for bot blocking
    private static final boolean BLOCK_BOTS = false;

    // keywords to detect blocked bots (case-insensitive)
    private static final String[] BLOCK_KEYWORDS = {
        "premium", "gift"
    };

    // hide blocked bots from chat list and search
    private static final boolean HIDE_BOTS = false;

    // block any payment screen (checkout, pay, sberpay, add card, payment info)
    private static final boolean BLOCK_PAYMENTS = true;

    private static final String TAG = "TelegramNoPayment";

    private static final String TARGET_MESSAGES_CONTROLLER = "org.telegram.messenger.MessagesController";
    private static final String TARGET_USER_CLASS = "org.telegram.tgnet.TLRPC$User";
    private static final String TARGET_CHAT_ACTIVITY = "org.telegram.ui.ChatActivity";
    private static final String TARGET_DIALOGS_ACTIVITY = "org.telegram.ui.DialogsActivity";
    private static final String TARGET_DIALOGS_SEARCH_ADAPTER = "org.telegram.ui.Adapters.DialogsSearchAdapter";
    private static final String DIALOG_ID_KEY = "dialog_id";

    // payment screen classes (activity or basefragment)
    private static final String[] TARGET_PAYMENT_SCREENS = {
        "org.telegram.ui.PaymentFormActivity",
        "org.telegram.ui.BotPaymentActivity",
        "org.telegram.ui.PaymentActivity"
    };

    // bot ids detected as blocked
    private static final Set<Long> blockedBotIds =
        Collections.newSetFromMap(new ConcurrentHashMap<>());

    // bot ids whose chat is currently being closed
    private static final Set<Long> closingBotIds =
        Collections.newSetFromMap(new ConcurrentHashMap<>());

    // reflection caches
    private static final Map<Class<?>, Map<String, Field>> fieldCache =
        new ConcurrentHashMap<>();
    private static final Map<Class<?>, Map<String, Method>> methodCache =
        new ConcurrentHashMap<>();

    private volatile boolean installed = false;

    private static void logI(String msg) {
        if (DEBUG) Log.i(TAG, msg);
    }

    private static void logW(String msg) {
        if (DEBUG) Log.w(TAG, msg);
    }

    private static void logE(String msg) {
        if (DEBUG) Log.e(TAG, msg);
    }

    private static void logE(String msg, Throwable t) {
        if (DEBUG) Log.e(TAG, msg, t);
    }

    private static String str(Object o) {
        return o == null ? "null" : o.toString();
    }

    private static Field findField(Class<?> cls, String name) {
        Map<String, Field> cache = fieldCache.get(cls);
        if (cache != null) {
            Field cached = cache.get(name);
            if (cached != null) {
                return cached;
            }
        }
        Class<?> c = cls;
        while (c != null) {
            try {
                Field f = c.getDeclaredField(name);
                fieldCache.computeIfAbsent(cls, k -> new ConcurrentHashMap<>()).put(name, f);
                return f;
            } catch (NoSuchFieldException ignored) {
                c = c.getSuperclass();
            }
        }
        return null;
    }

    private static Method findMethod(Class<?> cls, String name, int paramCount) {
        Map<String, Method> cache = methodCache.get(cls);
        String key = name + "/" + paramCount;
        if (cache != null) {
            Method cached = cache.get(key);
            if (cached != null) {
                return cached;
            }
        }
        Class<?> c = cls;
        while (c != null) {
            try {
                for (Method m : c.getDeclaredMethods()) {
                    if (m.getName().equals(name) && m.getParameterCount() == paramCount) {
                        methodCache.computeIfAbsent(cls, k -> new ConcurrentHashMap<>()).put(key, m);
                        return m;
                    }
                }
            } catch (Throwable ignored) {
            }
            c = c.getSuperclass();
        }
        return null;
    }

    private static Object getField(Object obj, String name) {
        if (obj == null) {
            return null;
        }
        try {
            Field f = findField(obj.getClass(), name);
            if (f == null) {
                return null;
            }
            f.setAccessible(true);
            return f.get(obj);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void setField(Object obj, String name, Object value) {
        if (obj == null) {
            return;
        }
        try {
            Field f = findField(obj.getClass(), name);
            if (f == null) {
                return;
            }
            f.setAccessible(true);
            f.set(obj, value);
        } catch (Throwable t) {
            logE("setField(" + name + ") error", t);
        }
    }

    private static boolean getBoolField(Object obj, String name) {
        Object v = getField(obj, name);
        return v instanceof Boolean && (Boolean) v;
    }

    private static long getLongField(Object obj, String name) {
        Object v = getField(obj, name);
        if (v instanceof Long) {
            return (Long) v;
        }
        if (v instanceof Integer) {
            return ((Integer) v).longValue();
        }
        return 0L;
    }

    private static String describeUser(Object user) {
        if (user == null) {
            return "user=null";
        }
        return "user{id=" + str(getField(user, "id"))
            + ", first=" + str(getField(user, "first_name"))
            + ", username=" + str(getField(user, "username"))
            + ", bot=" + str(getField(user, "bot"))
            + ", flags=0x" + Integer.toHexString((int) getLongField(user, "flags")) + "}";
    }

    @Override
    public void onModuleLoaded(XposedModuleInterface.ModuleLoadedParam param) {
        logI("onModuleLoaded: process=" + param.getProcessName());
    }

    @Override
    public void onPackageReady(XposedModuleInterface.PackageReadyParam param) {
        String pkg = param.getPackageName();
        logI("onPackageReady: pkg=" + pkg);
        try {
            ClassLoader cl = param.getClassLoader();
            Class<?> mc;
            Class<?> userCls;
            try {
                mc = cl.loadClass(TARGET_MESSAGES_CONTROLLER);
                userCls = cl.loadClass(TARGET_USER_CLASS);
            } catch (Throwable t) {
                logI("onPackageReady: not telegram, skip " + pkg);
                return;
            }
            if (installed) {
                return;
            }
            installed = true;
            installHooks(cl, mc, userCls);
        } catch (Throwable t) {
            logE("onPackageReady error", t);
        }
    }

    private void installHooks(ClassLoader cl, Class<?> mc, Class<?> userCls) {
        logI("installHooks: BLOCK_BOTS=" + BLOCK_BOTS
            + ", HIDE_BOTS=" + HIDE_BOTS
            + ", BLOCK_PAYMENTS=" + BLOCK_PAYMENTS);
        try {
            if (BLOCK_BOTS) {
                hookPutUser(mc, userCls);
                if (HIDE_BOTS) {
                    hookGetDialogs(mc);
                    hookGetAllDialogs(mc);
                    hookDialogsSearchAdapter(cl);
                }
                hookBotChatActivity(cl);
            }
            if (BLOCK_PAYMENTS) {
                hookPaymentScreens(cl);
            }
            logI("installHooks: done");
        } catch (Throwable t) {
            logE("installHooks error", t);
        }
    }

    private void hookPutUser(Class<?> mc, Class<?> userCls) {
        int count = 0;
        for (Method m : mc.getDeclaredMethods()) {
            if (!"putUser".equals(m.getName())) {
                continue;
            }
            hook(m).intercept(chain -> {
                try {
                    for (Object arg : chain.getArgs()) {
                        if (arg != null && userCls.isInstance(arg) && isBlockedBot(arg)) {
                            long id = getLongField(arg, "id");
                            if (id != 0L) {
                                blockedBotIds.add(id);
                            }
                            if (HIDE_BOTS) {
                                neutralizeUser(arg);
                            }
                        }
                    }
                } catch (Throwable t) {
                    logE("putUser hook error", t);
                }
                return chain.proceed();
            });
            count++;
        }
        logI("hookPutUser: hooked=" + count);
    }

    private void hookGetDialogs(Class<?> mc) {
        int count = 0;
        for (Method m : mc.getDeclaredMethods()) {
            if (!"getDialogs".equals(m.getName())) {
                continue;
            }
            hook(m).intercept(chain -> {
                Object result = chain.proceed();
                if (!HIDE_BOTS) {
                    return result;
                }
                Object filtered = filterDialogs(result);
                return filtered != null ? filtered : result;
            });
            count++;
        }
        logI("hookGetDialogs: hooked=" + count);
    }

    private void hookGetAllDialogs(Class<?> mc) {
        Method getAllDialogs = findMethod(mc, "getAllDialogs", 0);
        if (getAllDialogs == null) {
            return;
        }
        hook(getAllDialogs).intercept(chain -> {
            Object result = chain.proceed();
            if (!HIDE_BOTS) {
                return result;
            }
            Object filtered = filterDialogs(result);
            return filtered != null ? filtered : result;
        });
    }

    private void hookDialogsSearchAdapter(ClassLoader cl) {
        try {
            Class<?> dsa = cl.loadClass(TARGET_DIALOGS_SEARCH_ADAPTER);
            for (Method m : dsa.getDeclaredMethods()) {
                if (!"getItem".equals(m.getName())) {
                    continue;
                }
                hook(m).intercept(chain -> {
                    Object result = chain.proceed();
                    if (!HIDE_BOTS || result == null) {
                        return result;
                    }
                    long id = getLongField(result, "id");
                    if (id != 0L && blockedBotIds.contains(id)) {
                        return null;
                    }
                    return result;
                });
            }
        } catch (Throwable t) {
            logE("hookDialogsSearchAdapter error", t);
        }
    }

    private Object filterDialogs(Object result) {
        if (!(result instanceof List)) {
            return null;
        }
        List<?> list = (List<?>) result;
        if (list.isEmpty()) {
            return null;
        }
        List<Object> keep = null;
        int index = 0;
        for (Object dialog : list) {
            long dialogId = getLongField(dialog, "id");
            long peerId = Math.abs(dialogId);
            if (blockedBotIds.contains(peerId)) {
                if (keep == null) {
                    keep = new ArrayList<>(list.size());
                    for (int i = 0; i < index; i++) {
                        keep.add(list.get(i));
                    }
                }
            } else if (keep != null) {
                keep.add(dialog);
            }
            index++;
        }
        if (keep == null) {
            return null;
        }
        if (result instanceof ArrayList) {
            try {
                ((ArrayList<?>) result).clear();
                ((ArrayList<Object>) result).addAll(keep);
                return result;
            } catch (Throwable t) {
                logE("filterDialogs in-place error", t);
            }
        }
        return new ArrayList<>(keep);
    }

    private void hookBotChatActivity(ClassLoader cl) {
        try {
            Class<?> chatActivity = cl.loadClass(TARGET_CHAT_ACTIVITY);
            int count = 0;
            for (Method m : chatActivity.getDeclaredMethods()) {
                String n = m.getName();
                if (!"onCreate".equals(n) && !"onResume".equals(n)
                    && !"onPause".equals(n) && !"onDestroy".equals(n)) {
                    continue;
                }
                hook(m).intercept(chain -> {
                    Object result = chain.proceed();
                    Object thisObj = chain.getThisObject();
                    if (thisObj == null) {
                        return result;
                    }
                    long dialogId = Math.abs(readDialogId(thisObj));
                    if (dialogId == 0L) {
                        return result;
                    }
                    if ("onPause".equals(n) || "onDestroy".equals(n)) {
                        closingBotIds.remove(dialogId);
                        return result;
                    }
                    if (!isBotBlockedById(cl, dialogId) && !blockedBotIds.contains(dialogId)) {
                        return result;
                    }
                    if (!blockedBotIds.contains(dialogId)) {
                        blockedBotIds.add(dialogId);
                    }
                    if (!closingBotIds.add(dialogId)) {
                        return result;
                    }
                    logI("ChatActivity." + n + ": blocked id=" + dialogId + ", closing");
                    closeBotChat(thisObj, n, dialogId);
                    return result;
                });
                count++;
            }
            logI("hookBotChatActivity: hooked=" + count);
        } catch (Throwable t) {
            logE("hookBotChatActivity error", t);
        }
    }

    private void closeBotChat(Object thisObj, String methodName, long dialogId) {
        boolean closed = closeFragment(thisObj, "ChatActivity", methodName);
        if (!closed) {
            openDialogsFragment(thisObj, "ChatActivity", methodName);
        } else {
            logI("ChatActivity." + methodName + ": closed id=" + dialogId);
        }
    }

    private void hookPaymentScreens(ClassLoader cl) {
        for (String name : TARGET_PAYMENT_SCREENS) {
            try {
                Class<?> cls = cl.loadClass(name);
                logI("hookPaymentScreens: loaded " + cls.getName()
                    + " super=" + (cls.getSuperclass() != null ? cls.getSuperclass().getName() : "null"));
                int count = 0;
                for (Method m : cls.getDeclaredMethods()) {
                    String n = m.getName();
                    if (!"onCreate".equals(n) && !"onResume".equals(n)
                        && !"onPause".equals(n) && !"onDestroy".equals(n)) {
                        continue;
                    }
                    hook(m).intercept(chain -> {
                        Object result = chain.proceed();
                        Object thisObj = chain.getThisObject();
                        if (thisObj == null) {
                            return result;
                        }
                        if ("onPause".equals(n) || "onDestroy".equals(n)) {
                            return result;
                        }
                        logI("PaymentScreen." + cls.getSimpleName() + "." + n + ": blocked, closing");
                        closePaymentScreen(thisObj, cls.getSimpleName(), n);
                        return result;
                    });
                    count++;
                }
                logI("hookPaymentScreens: hooked=" + count + " for " + name);
            } catch (Throwable t) {
                logW("hookPaymentScreens: " + name + " not found");
            }
        }
    }

    private void closePaymentScreen(Object thisObj, String className, String methodName) {
        boolean closed = closeFragment(thisObj, "PaymentScreen", methodName);
        if (closed) {
            logI("PaymentScreen." + className + "." + methodName + ": fragment closed");
        } else {
            openDialogsFragment(thisObj, "PaymentScreen", methodName);
        }
    }

    private boolean closeFragment(Object thisObj, String tag, String methodName) {
        Method getParentLayout = findMethod(thisObj.getClass(), "getParentLayout", 0);
        if (getParentLayout == null) {
            logW(tag + "." + methodName + ": getParentLayout() not found");
            return false;
        }
        try {
            getParentLayout.setAccessible(true);
            Object layout = getParentLayout.invoke(thisObj);
            if (layout == null) {
                logW(tag + "." + methodName + ": parentLayout is null");
                return false;
            }
            Method closeLast = findMethod(layout.getClass(), "closeLastFragment", 1);
            if (closeLast == null) {
                logW(tag + "." + methodName + ": closeLastFragment(boolean) not found");
                return false;
            }
            closeLast.setAccessible(true);
            closeLast.invoke(layout, true);
            logI(tag + "." + methodName + ": closeLastFragment(true) invoked");
            return true;
        } catch (Throwable t) {
            logE(tag + "." + methodName + ": closeLastFragment error", t);
            return false;
        }
    }

    private void openDialogsFragment(Object thisObj, String tag, String methodName) {
        try {
            Method getParentLayout = findMethod(thisObj.getClass(), "getParentLayout", 0);
            if (getParentLayout == null) {
                return;
            }
            getParentLayout.setAccessible(true);
            Object layout = getParentLayout.invoke(thisObj);
            if (layout == null) {
                return;
            }
            ClassLoader cl = thisObj.getClass().getClassLoader();
            Class<?> dialogsActivity = cl.loadClass(TARGET_DIALOGS_ACTIVITY);
            Object dialogs = dialogsActivity.getConstructor(Bundle.class).newInstance((Object) null);
            Method presentFragment = findMethod(layout.getClass(), "presentFragment", 1);
            if (presentFragment == null) {
                return;
            }
            presentFragment.setAccessible(true);
            presentFragment.invoke(layout, dialogs);
            logI(tag + "." + methodName + ": presentFragment(DialogsActivity) invoked");
        } catch (Throwable t) {
            logE(tag + "." + methodName + ": openDialogsFragment error", t);
        }
    }

    private boolean isBotBlockedById(ClassLoader cl, long id) {
        try {
            Class<?> mc = cl.loadClass(TARGET_MESSAGES_CONTROLLER);
            Method getInstance = findMethod(mc, "getInstance", 1);
            if (getInstance == null) {
                return false;
            }
            getInstance.setAccessible(true);
            Object inst = getInstance.invoke(null, 0);
            if (inst == null) {
                return false;
            }
            Method getUser = findMethod(mc, "getUser", 1);
            if (getUser == null) {
                return false;
            }
            getUser.setAccessible(true);
            Object user = getUser.invoke(inst, id);
            if (user == null) {
                return false;
            }
            return isBlockedBot(user);
        } catch (Throwable t) {
            return false;
        }
    }

    private static void neutralizeUser(Object user) {
        try {
            setField(user, "bot", false);
            setField(user, "username", null);
            setField(user, "first_name", "");
            setField(user, "last_name", "");
        } catch (Throwable t) {
            logE("neutralizeUser error", t);
        }
    }

    private long readDialogId(Object chatActivity) {
        try {
            Method getDialogId = findMethod(chatActivity.getClass(), "getDialogId", 0);
            if (getDialogId != null) {
                getDialogId.setAccessible(true);
                Object v = getDialogId.invoke(chatActivity);
                long id = 0L;
                if (v instanceof Long) {
                    id = (Long) v;
                } else if (v instanceof Integer) {
                    id = ((Integer) v).longValue();
                }
                if (id != 0L) {
                    return id;
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            Method getArguments = findMethod(chatActivity.getClass(), "getArguments", 0);
            if (getArguments != null) {
                getArguments.setAccessible(true);
                Object args = getArguments.invoke(chatActivity);
                if (args instanceof Bundle) {
                    return ((Bundle) args).getLong(DIALOG_ID_KEY, 0L);
                }
            }
        } catch (Throwable ignored) {
        }
        return 0L;
    }

    static boolean isBlockedBot(Object user) {
        if (user == null) {
            return false;
        }
        try {
            boolean botField = getBoolField(user, "bot");
            int flags = (int) getLongField(user, "flags");
            boolean flagBot = (flags & 0x4000) != 0;
            String uname = str(getField(user, "username"));
            boolean usernameBot = uname.toLowerCase(Locale.ROOT).endsWith("bot");
            boolean isBot = botField || flagBot || usernameBot;
            if (!isBot) {
                return false;
            }
            String first = str(getField(user, "first_name"));
            String last = str(getField(user, "last_name"));
            String all = (first + " " + last + " " + uname).toLowerCase(Locale.ROOT);
            for (String kw : BLOCK_KEYWORDS) {
                if (all.contains(kw)) {
                    return true;
                }
            }
            return false;
        } catch (Throwable t) {
            return false;
        }
    }
}
