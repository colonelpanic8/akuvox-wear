package com.ivanmalison.akuvoxwear.bridge;

import android.content.ContentProviderClient;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.RemoteException;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/** Opens the SmartPlus door through the app's own API classes, optionally pinning a Mova reminder. */
final class DoorUnlocker {
    static final String PIN_NOT_REQUESTED = "none";
    static final String PIN_ARMED = "armed";
    static final String PIN_FAILED = "failed";

    static final String REASON_NOTIFICATIONS_DISABLED = "notifications_disabled";
    static final String REASON_MOVA_UNAVAILABLE = "mova_unavailable";
    static final String REASON_INVALID_ARGUMENTS = "invalid_arguments";

    static final String MOVA_AUTHORITY = "com.colonelpanic.mova.provider";
    static final long UNLOCK_TIMEOUT_MS = 12_000;
    static final long PIN_TIMEOUT_MS = 8_000;
    static final long MAX_OPERATION_MS = UNLOCK_TIMEOUT_MS + PIN_TIMEOUT_MS + 3_000;

    private static final String TAG = "SmartPlusWear";
    private static final long PIN_RETRY_DELAY_MS = 500;
    private static final int PIN_MAX_ATTEMPTS = 2;

    private static final String MOVA_PROVIDER_URI = "content://" + MOVA_AUTHORITY;
    private static final String PIN_KEY = "akuvox-wear-unlock";

    interface Callback {
        /** Called exactly once, on any thread. */
        void onResult(boolean success, String pin, String message);
    }

    private interface UnlockCallback {
        void complete(boolean success, String message);
    }

    interface PinAttempt {
        /** Runs one attempt against Mova; returns null on a transient failure worth retrying. */
        PinResult attempt() throws Exception;
    }

    private record FavoriteRelay(String deviceId, String accountSip, String relayType, int relayId) {}

    record PinResult(boolean armed, String reasonCode) {}

    private final Context context;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private DoorUnlocker(Context context) {
        this.context = context.getApplicationContext();
    }

    static boolean isMovaAvailable(Context context) {
        try {
            return context.getApplicationContext()
                    .getPackageManager()
                    .resolveContentProvider(MOVA_AUTHORITY, 0) != null;
        } catch (RuntimeException exception) {
            Log.w(TAG, "Unable to query Mova availability", exception);
            return false;
        }
    }

    /** @param pinChoice one of the {@code UnlockSettings.PIN_CHOICE_*} values. */
    static void unlock(Context context, String pinChoice, Callback callback) {
        new DoorUnlocker(context).start(pinChoice, callback);
    }

    /** Tests Mova pinning with {@code settings} without opening any door. */
    static void testPin(Context context, UnlockSettings settings, Callback callback) {
        new DoorUnlocker(context).startPinTest(settings, callback);
    }

    private void start(String pinChoice, Callback callback) {
        UnlockSettings settings = UnlockSettings.load(context);
        boolean armPin = settings.armPin(pinChoice);
        Log.i(TAG, "Unlocking, pin choice " + pinChoice + (armPin ? ", will pin" : ", no pin"));
        AtomicBoolean completed = new AtomicBoolean(false);
        AtomicBoolean unlockDone = new AtomicBoolean(false);
        Object timeoutLock = new Object();
        Runnable[] activeTimeout = new Runnable[1];
        PowerManager.WakeLock wakeLock = acquireWakeLock(MAX_OPERATION_MS);

        Callback once = (success, pin, message) -> {
            if (!completed.compareAndSet(false, true)) {
                return;
            }
            synchronized (timeoutLock) {
                if (activeTimeout[0] != null) {
                    mainHandler.removeCallbacks(activeTimeout[0]);
                    activeTimeout[0] = null;
                }
            }
            Log.i(TAG, "Unlock finished: " + (success ? "success" : "failure") + ", pin " + pin);
            try {
                callback.onResult(success, pin, message);
            } finally {
                releaseWakeLock(wakeLock);
            }
        };

        Runnable unlockTimeout = () -> once.onResult(false, PIN_NOT_REQUESTED, "SmartPlus timed out");
        synchronized (timeoutLock) {
            activeTimeout[0] = unlockTimeout;
            mainHandler.postDelayed(unlockTimeout, UNLOCK_TIMEOUT_MS);
        }

        mainHandler.post(() -> {
            try {
                requestFavoriteDoorUnlock((success, message) -> {
                    if (!unlockDone.compareAndSet(false, true)) {
                        return;
                    }
                    if (!success || !armPin) {
                        once.onResult(success, PIN_NOT_REQUESTED, message);
                        return;
                    }
                    // Give Mova its own timeout budget so a slow SmartPlus response never
                    // starves a cold start or misreports an opened door as a SmartPlus timeout.
                    synchronized (timeoutLock) {
                        if (completed.get()) {
                            return;
                        }
                        if (activeTimeout[0] != null) {
                            mainHandler.removeCallbacks(activeTimeout[0]);
                        }
                        Runnable pinTimeout = () -> once.onResult(true, PIN_FAILED, "Door opened; Mova timed out");
                        activeTimeout[0] = pinTimeout;
                        mainHandler.postDelayed(pinTimeout, PIN_TIMEOUT_MS);
                    }
                    // Mova may need a cold start, so stay off the main thread.
                    new Thread(() -> {
                        PinResult pin = armMovaPin(settings);
                        once.onResult(true, pin.armed() ? PIN_ARMED : PIN_FAILED, pinMessage(pin));
                    }, TAG + "Pin").start();
                });
            } catch (ReflectiveOperationException | RuntimeException | LinkageError exception) {
                Log.e(TAG, "Unable to request SmartPlus unlock", exception);
                once.onResult(false, PIN_NOT_REQUESTED, "SmartPlus bridge failed");
            }
        });
    }

    private void startPinTest(UnlockSettings settings, Callback callback) {
        Log.i(TAG, "Testing Mova pin: " + settings.pinTitle() + " (" + settings.pinIntervalMinutes() + "m)");
        AtomicBoolean completed = new AtomicBoolean(false);
        Object timeoutLock = new Object();
        Runnable[] activeTimeout = new Runnable[1];
        PowerManager.WakeLock wakeLock = acquireWakeLock(PIN_TIMEOUT_MS + 2_000);

        Callback once = (success, pin, message) -> {
            if (!completed.compareAndSet(false, true)) {
                return;
            }
            synchronized (timeoutLock) {
                if (activeTimeout[0] != null) {
                    mainHandler.removeCallbacks(activeTimeout[0]);
                    activeTimeout[0] = null;
                }
            }
            Log.i(TAG, "Pin test finished: " + (success ? "success" : "failure") + ", pin " + pin);
            try {
                callback.onResult(success, pin, message);
            } finally {
                releaseWakeLock(wakeLock);
            }
        };

        Runnable pinTimeout = () -> once.onResult(false, PIN_FAILED, "Mova timed out");
        synchronized (timeoutLock) {
            activeTimeout[0] = pinTimeout;
            mainHandler.postDelayed(pinTimeout, PIN_TIMEOUT_MS);
        }

        new Thread(() -> {
            PinResult pin = armMovaPin(settings);
            once.onResult(pin.armed(), pin.armed() ? PIN_ARMED : PIN_FAILED, testPinMessage(pin));
        }, TAG + "PinTest").start();
    }

    static String pinMessage(PinResult pin) {
        if (pin.armed()) {
            return "Door opened, reminder set";
        }
        if (REASON_NOTIFICATIONS_DISABLED.equals(pin.reasonCode())) {
            return "Door opened; turn on Mova notifications";
        }
        if (REASON_MOVA_UNAVAILABLE.equals(pin.reasonCode())) {
            return "Door opened; Mova not available";
        }
        if (REASON_INVALID_ARGUMENTS.equals(pin.reasonCode())) {
            return "Door opened; check reminder settings";
        }
        return "Door opened, reminder not set";
    }

    static String testPinMessage(PinResult pin) {
        if (pin.armed()) {
            return "Reminder set in Mova";
        }
        if (REASON_NOTIFICATIONS_DISABLED.equals(pin.reasonCode())) {
            return "Turn on Mova notifications and pin channels";
        }
        if (REASON_MOVA_UNAVAILABLE.equals(pin.reasonCode())) {
            return "Mova is not installed or not reachable";
        }
        if (REASON_INVALID_ARGUMENTS.equals(pin.reasonCode())) {
            return "Mova rejected the reminder settings";
        }
        return "Mova did not set the reminder";
    }

    private PinResult armMovaPin(UnlockSettings settings) {
        Bundle extras = new Bundle();
        extras.putString("title", settings.pinTitle());
        extras.putInt("escalate_minutes", settings.pinIntervalMinutes());
        extras.putInt("nag_minutes", settings.pinIntervalMinutes());
        extras.putString("key", PIN_KEY);
        return executeWithRetry(PIN_MAX_ATTEMPTS, PIN_RETRY_DELAY_MS, () -> callMovaProvider(settings, extras));
    }

    private PinResult callMovaProvider(UnlockSettings settings, Bundle extras) throws RemoteException {
        try (ContentProviderClient client = context.getContentResolver()
                .acquireUnstableContentProviderClient(Uri.parse(MOVA_PROVIDER_URI))) {
            if (client == null) {
                Log.w(TAG, "Mova content provider is not available");
                return new PinResult(false, REASON_MOVA_UNAVAILABLE);
            }
            Bundle result = client.call("arm_pin", null, extras);
            if (result == null) {
                Log.w(TAG, "Mova returned no result from arm_pin");
                return null;
            }
            String status = result.getString("status");
            if ("completed".equals(status)) {
                Log.i(TAG, "Mova pin armed: " + settings.pinTitle());
                return new PinResult(true, null);
            }
            String reasonCode = result.getString("reason_code");
            String message = result.getString("message");
            Log.w(TAG, "Mova did not arm the pin (status=" + status + ", reason=" + reasonCode + "): " + message);
            return new PinResult(false, reasonCode);
        }
    }

    static PinResult executeWithRetry(int maxAttempts, long retryDelayMs, PinAttempt attempt) {
        for (int i = 1; i <= maxAttempts; i++) {
            try {
                PinResult result = attempt.attempt();
                if (result != null) {
                    return result;
                }
            } catch (Exception exception) {
                logWarning("Unable to ask Mova for a pin (attempt " + i + "/" + maxAttempts + ")", exception);
            }
            if (i < maxAttempts && retryDelayMs > 0) {
                try {
                    Thread.sleep(retryDelayMs);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return new PinResult(false, null);
                }
            }
        }
        return new PinResult(false, null);
    }

    private static void logWarning(String message, Throwable throwable) {
        try {
            Log.w(TAG, message, throwable);
        } catch (RuntimeException ignored) {
            // android.util.Log throws in pure JVM unit tests.
        }
    }

    private PowerManager.WakeLock acquireWakeLock(long timeoutMs) {
        try {
            PowerManager powerManager = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            PowerManager.WakeLock wakeLock = powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    TAG + ":unlock"
            );
            wakeLock.setReferenceCounted(false);
            wakeLock.acquire(timeoutMs);
            return wakeLock;
        } catch (RuntimeException exception) {
            Log.w(TAG, "Unable to hold phone awake for unlock", exception);
            return null;
        }
    }

    private static void releaseWakeLock(PowerManager.WakeLock wakeLock) {
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
    }

    private void requestFavoriteDoorUnlock(UnlockCallback callback) throws ReflectiveOperationException {
        ClassLoader loader = context.getClassLoader();
        Class<?> favoriteModelClass = Class.forName(
                "com.akuvox.mobile.libcommon.model.config.FavouriteRelayBeanModel", true, loader);
        Object favoriteModel = favoriteModelClass.getMethod("getInstance").invoke(null);
        Object favoriteData = favoriteModelClass.getMethod("getData").invoke(favoriteModel);
        if (favoriteData instanceof List<?> favorites) {
            FavoriteRelay favorite = findRemoteRelay(favorites);
            if (favorite != null) {
                Log.i(TAG, "Using favorite remote-unlock door");
                requestDoorUnlock(favorite, callback);
                return;
            }
        }

        List<FavoriteRelay> availableRelays = findAvailableRemoteRelays(loader);
        if (availableRelays.isEmpty()) {
            callback.complete(false, "No remote-unlock door available");
            return;
        }
        if (availableRelays.size() > 1) {
            Log.i(TAG, "Found multiple remote-unlock doors without a favorite");
            callback.complete(false, "Multiple doors available; favorite one in SmartPlus");
            return;
        }

        Log.i(TAG, "Using sole available remote-unlock door");
        requestDoorUnlock(availableRelays.get(0), callback);
    }

    private void requestDoorUnlock(FavoriteRelay relay, UnlockCallback callback)
            throws ReflectiveOperationException {
        ClassLoader loader = context.getClassLoader();
        Map<String, String> params = new HashMap<>();
        params.put("mac", relay.deviceId);
        params.put("site", relay.accountSip);
        params.put(relay.relayType, Integer.toString(relay.relayId));

        Class<?> systemToolsClass = Class.forName(
                "com.akuvox.mobile.libcommon.utils.SystemTools", true, loader);
        String traceId = (String) systemToolsClass.getMethod("getUnlockTraceId").invoke(null);
        params.put("trace_id", traceId);

        Class<?> resultClass = Class.forName(
                "com.akuvox.mobile.libcommon.data.response.DataResult$Result", true, loader);
        Object resultCallback = Proxy.newProxyInstance(
                loader,
                new Class<?>[]{resultClass},
                (proxy, method, args) -> handleApiCallback(proxy, method, args, callback)
        );

        Class<?> apiModelClass = Class.forName(
                "com.akuvox.mobile.libcommon.model.ApiDataModel", true, loader);
        Object apiModel = apiModelClass.getMethod("getInstance").invoke(null);
        Method requestOpenDoor = apiModelClass.getMethod("requestOpenDoor", Map.class, resultClass);
        requestOpenDoor.invoke(apiModel, params, resultCallback);
    }

    private List<FavoriteRelay> findAvailableRemoteRelays(ClassLoader loader)
            throws ReflectiveOperationException {
        Class<?> deviceModelClass = Class.forName(
                "com.akuvox.mobile.libcommon.model.config.DeviceModel", true, loader);
        Object deviceModel = deviceModelClass.getMethod("getInstance").invoke(null);
        Object deviceData = deviceModelClass.getMethod("getData").invoke(deviceModel);
        if (!(deviceData instanceof List<?> devices)) {
            return new ArrayList<>();
        }

        Class<?> deviceDataClass = Class.forName(
                "com.akuvox.mobile.libcommon.bean.DeviceData", true, loader);
        Class<?> unlockParamsClass = Class.forName(
                "com.akuvox.mobile.libcommon.params.UnlockParams", true, loader);
        Class<?> unlockParamsToolsClass = Class.forName(
                "com.akuvox.mobile.libcommon.utils.UnlockParamsTools", true, loader);
        Method buildUnlockParams = unlockParamsToolsClass.getMethod(
                "buildUnlockParams",
                deviceDataClass,
                boolean.class,
                boolean.class,
                boolean.class,
                boolean.class
        );
        Field accountSipField = unlockParamsClass.getField("accountSip");
        Field deviceMacField = unlockParamsClass.getField("deviceMac");
        Field relayListField = unlockParamsClass.getField("relayList");
        Map<String, FavoriteRelay> relays = new LinkedHashMap<>();

        for (Object device : devices) {
            if (!deviceDataClass.isInstance(device)) {
                continue;
            }
            Object unlockParams = buildUnlockParams.invoke(null, device, false, true, true, false);
            if (unlockParams == null) {
                continue;
            }
            String accountSip = stringValue(accountSipField.get(unlockParams));
            String deviceMac = stringValue(deviceMacField.get(unlockParams));
            Object relayData = relayListField.get(unlockParams);
            if (accountSip == null || !(relayData instanceof List<?> deviceRelays)) {
                continue;
            }

            for (Object relay : deviceRelays) {
                FavoriteRelay available = readAvailableRelay(relay, deviceMac, accountSip);
                if (available != null) {
                    String key = available.deviceId + '\0' + available.accountSip + '\0'
                            + available.relayType + '\0' + available.relayId;
                    relays.putIfAbsent(key, available);
                }
            }
        }
        return new ArrayList<>(relays.values());
    }

    private FavoriteRelay readAvailableRelay(Object relay, String fallbackDeviceId, String accountSip)
            throws ReflectiveOperationException {
        if (relay == null
                || !"com.akuvox.mobile.libcommon.bean.RelayBean".equals(relay.getClass().getName())) {
            return null;
        }
        Class<?> relayClass = relay.getClass();
        String relayType = apiRelayType(stringValue(relayClass.getField("type").get(relay)));
        String deviceId = stringValue(relayClass.getField("deviceMac").get(relay));
        if (deviceId == null) {
            deviceId = fallbackDeviceId;
        }
        if (relayType == null || deviceId == null) {
            return null;
        }
        int relayId = relayClass.getField("relay_id").getInt(relay);
        return new FavoriteRelay(deviceId, accountSip, relayType, relayId);
    }

    private FavoriteRelay findRemoteRelay(List<?> favorites) throws ReflectiveOperationException {
        for (Object favorite : favorites) {
            if (favorite == null) {
                continue;
            }
            Class<?> favoriteClass = favorite.getClass();
            int type = favoriteClass.getField("type").getInt(favorite);
            if (type != 1001) {
                continue;
            }

            Field mapField = favoriteClass.getField("stringMap");
            Object mapValue = mapField.get(favorite);
            if (!(mapValue instanceof Map<?, ?> stringMap)) {
                continue;
            }
            String relayType = apiRelayType(stringValue(stringMap.get("RelayType")));
            if (relayType == null) {
                continue;
            }
            String deviceId = stringValue(stringMap.get("DeviceId"));
            String accountSip = stringValue(stringMap.get("AccountSip"));
            if (deviceId == null || accountSip == null) {
                continue;
            }
            int relayId = favoriteClass.getField("relayId").getInt(favorite);
            return new FavoriteRelay(deviceId, accountSip, relayType, relayId);
        }
        return null;
    }

    private Object handleApiCallback(
            Object proxy,
            Method method,
            Object[] args,
            UnlockCallback callback
    ) throws ReflectiveOperationException {
        switch (method.getName()) {
            case "onSuccess":
            case "onSuccessObject":
                Object result = args == null || args.length == 0 ? null : args[0];
                if (result == null) {
                    callback.complete(false, "SmartPlus returned no result");
                    return null;
                }
                String code = stringValue(result.getClass().getMethod("getCode").invoke(result));
                String message = stringValue(result.getClass().getMethod("getMessage").invoke(result));
                boolean success = "0".equals(code);
                callback.complete(success, success ? "Door opened" : fallback(message, "SmartPlus rejected unlock"));
                return null;
            case "onFailure":
                String failure = args != null && args.length > 1 ? stringValue(args[1]) : null;
                callback.complete(false, fallback(failure, "SmartPlus unlock failed"));
                return null;
            case "toString":
                return TAG + "Callback";
            case "hashCode":
                return System.identityHashCode(proxy);
            case "equals":
                return args != null && args.length == 1 && proxy == args[0];
            default:
                return null;
        }
    }

    private static String apiRelayType(String relayType) {
        if ("Local".equals(relayType) || "relay".equals(relayType)) {
            return "relay";
        }
        return "security_relay".equals(relayType) ? relayType : null;
    }

    private static String stringValue(Object value) {
        if (value == null) {
            return null;
        }
        String string = value.toString();
        return string.isBlank() ? null : string;
    }

    private static String fallback(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
