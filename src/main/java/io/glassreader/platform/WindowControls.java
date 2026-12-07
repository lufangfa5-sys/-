package io.glassreader.platform;

import com.sun.jna.Native;
import com.sun.jna.Pointer;
import com.sun.jna.platform.win32.User32;
import com.sun.jna.platform.win32.WinDef.HWND;
import com.sun.jna.platform.win32.WinDef.LPARAM;
import com.sun.jna.platform.win32.WinDef.WPARAM;
import com.sun.jna.platform.win32.WinUser.MSG;
import com.sun.jna.ptr.IntByReference;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import javafx.application.Platform;
import javafx.stage.Stage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class WindowControls implements AutoCloseable {
    private static final Logger LOG = LoggerFactory.getLogger(WindowControls.class);
    private static final int EX_STYLE = -20;
    private static final int TRANSPARENT = 0x20;
    private static final int LAYERED = 0x80000;
    private static final int HOTKEY = 0x0312;
    private static final int QUIT = 0x0012;
    private final Stage stage;
    private final HWND window;
    private volatile int threadId;
    private volatile boolean restoreRegistered;
    private volatile boolean toggleRegistered;
    private boolean passthrough;

    public WindowControls(Stage stage, Runnable restore, Runnable toggleVisibility) {
        this.stage = stage;
        window = findWindow(stage.getTitle());
        if (window == null) return;
        var ready = new CountDownLatch(1);
        var thread = new Thread(() -> hotkeyLoop(restore, toggleVisibility, ready), "glass-reader-hotkeys");
        thread.setDaemon(true);
        thread.start();
        try { ready.await(400, TimeUnit.MILLISECONDS); }
        catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
    }

    private HWND findWindow(String title) {
        if (!com.sun.jna.Platform.isWindows()) return null;
        try {
            HWND[] found = {null};
            User32.INSTANCE.EnumWindows((candidate, unused) -> {
                var pid = new IntByReference();
                User32.INSTANCE.GetWindowThreadProcessId(candidate, pid);
                if (Integer.toUnsignedLong(pid.getValue()) != ProcessHandle.current().pid()) return true;
                char[] name = new char[256];
                User32.INSTANCE.GetWindowText(candidate, name, name.length);
                if (!title.equals(Native.toString(name))) return true;
                found[0] = candidate;
                return false;
            }, Pointer.NULL);
            return found[0];
        } catch (RuntimeException | LinkageError failure) {
            LOG.warn("Cannot locate the Windows reader window", failure);
            return null;
        }
    }

    private void hotkeyLoop(Runnable restore, Runnable toggleVisibility, CountDownLatch ready) {
        var user = User32.INSTANCE;
        try {
            threadId = com.sun.jna.platform.win32.Kernel32.INSTANCE.GetCurrentThreadId();
            var message = new MSG();
            user.PeekMessage(message, null, 0, 0, 0);
            int modifiers = 0x4000 | 0x0002 | 0x0001; // No repeat, Ctrl, Alt.
            restoreRegistered = user.RegisterHotKey(null, 1, modifiers, 'G');
            toggleRegistered = user.RegisterHotKey(null, 2, modifiers, 'H');
            ready.countDown();
            while (user.GetMessage(message, null, 0, 0) > 0) {
                if (message.message == HOTKEY) Platform.runLater(message.wParam.intValue() == 1 ? restore : toggleVisibility);
            }
        } catch (RuntimeException | LinkageError failure) {
            LOG.warn("Windows hotkeys are unavailable", failure);
        } finally {
            ready.countDown();
            if (restoreRegistered) user.UnregisterHotKey(null, 1);
            if (toggleRegistered) user.UnregisterHotKey(null, 2);
            restoreRegistered = false;
            toggleRegistered = false;
            threadId = 0;
        }
    }

    public boolean canPassthrough() { return window != null && restoreRegistered; }
    public boolean canHide() { return restoreRegistered || toggleRegistered; }
    public boolean isPassthrough() { return passthrough; }

    public boolean setPassthrough(boolean enabled) {
        if (enabled == passthrough) return true;
        if (window == null || (enabled && !canPassthrough())) return false;
        var user = User32.INSTANCE;
        // A hidden Stage may have recreated its HWND since startup.
        HWND active = findWindow(stage.getTitle());
        if (active == null) return false;
        int previous = user.GetWindowLong(active, EX_STYLE);
        int target = enabled ? previous | LAYERED | TRANSPARENT : previous & ~TRANSPARENT;
        user.SetWindowLong(active, EX_STYLE, target);
        if (((user.GetWindowLong(active, EX_STYLE) & TRANSPARENT) != 0) != enabled) return false;
        passthrough = enabled;
        return true;
    }

    @Override public void close() {
        if (threadId != 0) User32.INSTANCE.PostThreadMessage(threadId, QUIT, new WPARAM(0), new LPARAM(0));
    }
}
