package com.ivanmalison.akuvoxwear.bridge;

import android.os.Looper;
import android.util.Log;

import com.google.android.gms.tasks.Task;
import com.google.android.gms.tasks.Tasks;
import com.google.android.gms.wearable.MessageEvent;
import com.google.android.gms.wearable.Wearable;
import com.google.android.gms.wearable.WearableListenerService;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

public final class SmartPlusWearService extends WearableListenerService {
    private static final String TAG = "SmartPlusWear";
    private static final String REQUEST_PATH = "/akuvox/unlock/request";
    private static final String RESULT_PATH = "/akuvox/unlock/result";
    private static final long REPLY_WAIT_MS = 5_000;

    @Override
    public void onMessageReceived(MessageEvent event) {
        if (!REQUEST_PATH.equals(event.getPath())) {
            return;
        }

        String[] parts = new String(event.getData(), StandardCharsets.UTF_8).split("\0", -1);
        String requestId = parts[0];
        String sourceNodeId = event.getSourceNodeId();
        if (!isValidRequest(parts)) {
            Log.w(TAG, "Rejected malformed request from watch");
            awaitTask(sendResult(sourceNodeId, requestId, false, DoorUnlocker.PIN_NOT_REQUESTED, "Invalid watch request"));
            return;
        }
        Log.i(TAG, "Received unlock request from watch");
        CountDownLatch finished = new CountDownLatch(1);
        AtomicReference<Task<Integer>> replyTask = new AtomicReference<>();
        DoorUnlocker.unlock(
                this,
                parts[1],
                (success, pin, message) -> {
                    replyTask.set(sendResult(sourceNodeId, requestId, success, pin, message));
                    finished.countDown();
                }
        );
        // Keep the WearableListenerService binding alive until SmartPlus, the reminder,
        // and the watch reply finish so Android does not freeze the process in the background.
        if (Looper.myLooper() != Looper.getMainLooper()) {
            try {
                if (!finished.await(DoorUnlocker.MAX_OPERATION_MS, TimeUnit.MILLISECONDS)) {
                    Log.w(TAG, "Timed out waiting for unlock worker to finish");
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            awaitTask(replyTask.get());
        }
    }

    private static boolean isValidRequest(String[] parts) {
        if (parts.length != 2 || !UnlockSettings.isPinChoice(parts[1])) {
            return false;
        }
        try {
            UUID.fromString(parts[0]);
            return true;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private Task<Integer> sendResult(String nodeId, String requestId, boolean success, String pin, String message) {
        String safeMessage = message == null || message.isBlank()
                ? (success ? "Door opened" : "Unlock failed")
                : message.replace('\0', ' ');
        if (safeMessage.length() > 240) {
            safeMessage = safeMessage.substring(0, 240);
        }
        byte[] payload = (requestId + '\0' + success + '\0' + pin + '\0' + safeMessage)
                .getBytes(StandardCharsets.UTF_8);
        try {
            return Wearable.getMessageClient(this).sendMessage(nodeId, RESULT_PATH, payload)
                    .addOnFailureListener(exception -> Log.e(TAG, "Unable to reply to watch", exception));
        } catch (LinkageError | RuntimeException exception) {
            Log.e(TAG, "Unable to create reply to watch", exception);
            return null;
        }
    }

    private static void awaitTask(Task<Integer> task) {
        if (task == null || Looper.myLooper() == Looper.getMainLooper()) {
            return;
        }
        try {
            Tasks.await(task, REPLY_WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException | RuntimeException exception) {
            Log.w(TAG, "Unable to confirm watch reply delivery", exception);
        }
    }
}
