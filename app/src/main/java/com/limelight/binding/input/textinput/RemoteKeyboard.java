package com.limelight.binding.input.textinput;

import android.content.Context;
import android.os.Handler;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputConnectionWrapper;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;

import com.limelight.nvstream.NvConnection;
import com.limelight.nvstream.input.KeyboardPacket;

/**
 * Bridges Android's soft keyboard to the remote PC. A hidden, focusable EditText
 * hosts the IME; committed text goes through NvConnection.sendUtf8Text() (so Chinese,
 * uppercase and symbols all work) and editing keys are sent as Win32 virtual keys.
 */
public class RemoteKeyboard {
    private final Context context;
    private final NvConnection conn;
    private final FrameLayout root;
    private final EditText editText;
    private final InputMethodManager imm;
    private final Handler handler = new Handler();
    private boolean showing = false;
    private final Runnable showRetry = new Runnable() {
        @Override
        public void run() {
            if (showing) {
                editText.requestFocus();
                imm.showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT);
            }
        }
    };

    public RemoteKeyboard(Context context, NvConnection conn, FrameLayout root) {
        this.context = context;
        this.conn = conn;
        this.root = root;
        this.imm = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);

        editText = new HiddenEditText(context);
        editText.setAlpha(0.01f);
        editText.setFocusable(true);
        editText.setFocusableInTouchMode(true);
        editText.setInputType(InputType.TYPE_CLASS_TEXT |
                InputType.TYPE_TEXT_FLAG_MULTI_LINE |
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editText.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI |
                EditorInfo.IME_FLAG_NO_FULLSCREEN);
        editText.setGravity(Gravity.TOP | Gravity.LEFT);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(2, 2);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        root.addView(editText, lp);
    }

    public boolean isShowing() {
        return showing && imm != null && imm.isAcceptingText();
    }

    public void show() {
        showing = true;
        handler.removeCallbacks(showRetry);
        editText.requestFocus();
        imm.showSoftInput(editText, InputMethodManager.SHOW_FORCED);
        handler.postDelayed(showRetry, 120);
    }

    public void hide() {
        showing = false;
        handler.removeCallbacks(showRetry);
        try {
            imm.hideSoftInputFromWindow(editText.getWindowToken(), 0);
        } catch (Exception ignored) {
        }
        editText.clearFocus();
    }

    public void toggle() {
        if (showing) {
            hide();
        } else {
            show();
        }
    }

    public void destroy() {
        hide();
        if (editText.getParent() == root) {
            root.removeView(editText);
        }
    }

    private void tapVk(int vk) {
        conn.sendKeyboardInput((short) vk, KeyboardPacket.KEY_DOWN, (byte) 0, (byte) 0);
        conn.sendKeyboardInput((short) vk, KeyboardPacket.KEY_UP, (byte) 0, (byte) 0);
    }

    private void sendBackspaces(int count) {
        for (int i = 0; i < Math.min(count, 64); i++) {
            tapVk(0x08);
        }
    }

    private void sendDeletes(int count) {
        for (int i = 0; i < Math.min(count, 64); i++) {
            tapVk(0x2E);
        }
    }

    private class HiddenEditText extends EditText {
        HiddenEditText(Context c) {
            super(c);
        }

        @Override
        public InputConnection onCreateInputConnection(EditorInfo outAttrs) {
            InputConnection base = super.onCreateInputConnection(outAttrs);
            if (base == null) {
                return null;
            }
            outAttrs.imeOptions |= EditorInfo.IME_FLAG_NO_EXTRACT_UI |
                    EditorInfo.IME_FLAG_NO_FULLSCREEN;
            // Keep the IME open across Enter and provide explicit action labels
            outAttrs.imeOptions &= ~EditorInfo.IME_ACTION_DONE;
            return new RemoteInputConnection(base);
        }
    }

    private class RemoteInputConnection extends InputConnectionWrapper {
        RemoteInputConnection(InputConnection target) {
            super(target, true);
        }

        @Override
        public boolean commitText(CharSequence text, int newCursorPosition) {
            if (text != null && text.length() > 0 && conn != null) {
                conn.sendUtf8Text(text.toString());
            }
            // Never accumulate text in the hidden field
            return true;
        }

        @Override
        public boolean setComposingText(CharSequence text, int newCursorPosition) {
            // Swallow intermediate pinyin/japanese composition; commitText delivers the final text
            return true;
        }

        @Override
        public boolean commitCompletion(android.view.inputmethod.CompletionInfo text) {
            return true;
        }

        @Override
        public boolean finishComposingText() {
            return true;
        }

        @Override
        public boolean deleteSurroundingText(int beforeLength, int afterLength) {
            sendBackspaces(beforeLength);
            sendDeletes(afterLength);
            return true;
        }

        @Override
        public boolean deleteSurroundingTextInCodePoints(int beforeLength, int afterLength) {
            sendBackspaces(beforeLength);
            sendDeletes(afterLength);
            return true;
        }

        @Override
        public boolean performEditorAction(int actionCode) {
            tapVk(0x0D);
            return true;
        }

        @Override
        public boolean sendKeyEvent(KeyEvent event) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                int vk = 0;
                switch (event.getKeyCode()) {
                    case KeyEvent.KEYCODE_DEL:
                        vk = 0x08;
                        break;
                    case KeyEvent.KEYCODE_FORWARD_DEL:
                        vk = 0x2E;
                        break;
                    case KeyEvent.KEYCODE_ENTER:
                    case KeyEvent.KEYCODE_NUMPAD_ENTER:
                        vk = 0x0D;
                        break;
                    case KeyEvent.KEYCODE_TAB:
                        vk = 0x09;
                        break;
                    case KeyEvent.KEYCODE_ESCAPE:
                        vk = 0x1B;
                        break;
                    case KeyEvent.KEYCODE_DPAD_LEFT:
                        vk = 0x25;
                        break;
                    case KeyEvent.KEYCODE_DPAD_UP:
                        vk = 0x26;
                        break;
                    case KeyEvent.KEYCODE_DPAD_RIGHT:
                        vk = 0x27;
                        break;
                    case KeyEvent.KEYCODE_DPAD_DOWN:
                        vk = 0x28;
                        break;
                    case KeyEvent.KEYCODE_MOVE_HOME:
                        vk = 0x24;
                        break;
                    case KeyEvent.KEYCODE_MOVE_END:
                        vk = 0x23;
                        break;
                    default:
                        break;
                }
                if (vk != 0) {
                    tapVk(vk);
                    return true;
                }
            }
            return super.sendKeyEvent(event);
        }
    }
}
