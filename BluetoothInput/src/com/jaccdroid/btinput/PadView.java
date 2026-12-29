package com.jaccdroid.btinput;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.InputType;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.inputmethod.BaseInputConnection;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;

/** The touchpad. It also holds the focus, so that the on-screen keyboard types into it. */
final class PadView extends View {
    interface Sink {
        void move(float dx, float dy);
        void scroll(float x, float y);
        void click(int button);
        void drag(boolean down);
        void type(CharSequence text);
        void backspace(int count);
        boolean key(KeyEvent event);
    }

    private static final float SCROLL_DP = 14;

    private final Sink mSink;
    private final float mDensity;
    private final float mSlop;
    private final TextPaint mText = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint mLine = new Paint();
    private final String mHint;

    private float mX, mY, mDownX, mDownY;
    private long mDownAt, mTapAt, mMoveAt;
    private int mFingers;
    private boolean mMoved, mDragging, mSecondTap;

    PadView(Context context, Sink sink) {
        super(context);
        mSink = sink;
        mDensity = getResources().getDisplayMetrics().density;
        mSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        mHint = context.getString(R.string.pad_hint);
        mText.setColor(0x80ffffff);
        mText.setTextSize(14 * getResources().getDisplayMetrics().scaledDensity);
        mLine.setColor(0xff33b5e5);
        mLine.setStyle(Paint.Style.STROKE);
        mLine.setStrokeWidth(mDensity);
        setBackgroundColor(0xff1a1a1a);
        setFocusable(true);
        setFocusableInTouchMode(true);
        setContentDescription(mHint);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float half = mDensity / 2;
        canvas.drawRect(half, half, getWidth() - half, getHeight() - half, mLine);
        int width = (int) (getWidth() - 48 * mDensity);
        if (width <= 0) return;
        StaticLayout text = StaticLayout.Builder.obtain(mHint, 0, mHint.length(), mText, width)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).build();
        canvas.translate(24 * mDensity, (getHeight() - text.getHeight()) / 2f);
        text.draw(canvas);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = 0, y = 0;
        int up = e.getActionMasked() == MotionEvent.ACTION_POINTER_UP ? e.getActionIndex() : -1;
        int n = 0;
        for (int i = 0; i < e.getPointerCount(); i++) {
            if (i == up) continue;
            x += e.getX(i);
            y += e.getY(i);
            n++;
        }
        x /= n;
        y /= n;
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                mFingers = 1;
                mMoved = false;
                mDownX = x;
                mDownY = y;
                mDownAt = e.getEventTime();
                mSecondTap = mDownAt - mTapAt < ViewConfiguration.getDoubleTapTimeout();
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                mFingers = Math.max(mFingers, n);
                mDownX = x;
                mDownY = y;
                break;
            case MotionEvent.ACTION_MOVE:
                if (!mMoved && Math.hypot(x - mDownX, y - mDownY) > mSlop) {
                    mMoved = true;
                    mX = x;
                    mY = y;
                    if (mSecondTap && mFingers == 1) {
                        mDragging = true;
                        mSink.drag(true);
                    }
                }
                if (mMoved) {
                    float dx = (x - mX) / mDensity;
                    float dy = (y - mY) / mDensity;
                    if (mFingers > 1) {
                        if (n > 1) mSink.scroll(-dx / SCROLL_DP, dy / SCROLL_DP);
                    } else {
                        // Slow movement stays exact, fast movement covers more ground
                        float ms = Math.max(1, e.getEventTime() - mMoveAt);
                        float speed = (float) Math.hypot(dx, dy) / ms;
                        float gain = 1.2f + Math.min(2.5f, speed * 1.5f);
                        mSink.move(dx * gain, dy * gain);
                    }
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (mDragging) {
                    mDragging = false;
                    mSink.drag(false);
                } else if (!mMoved && e.getActionMasked() == MotionEvent.ACTION_UP
                        && e.getEventTime() - mDownAt < ViewConfiguration.getLongPressTimeout()) {
                    mSink.click(mFingers == 1 ? 1 : mFingers == 2 ? 2 : 4);
                    if (mFingers == 1) mTapAt = e.getEventTime();
                }
                break;
        }
        mX = x;
        mY = y;
        mMoveAt = e.getEventTime();
        return true;
    }

    @Override
    public boolean onCheckIsTextEditor() {
        return true;
    }

    @Override
    public InputConnection onCreateInputConnection(EditorInfo info) {
        // No suggestions and no learning: the text belongs to the other device
        info.inputType = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        info.imeOptions = EditorInfo.IME_ACTION_NONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI
                | EditorInfo.IME_FLAG_NO_FULLSCREEN | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING;
        return new BaseInputConnection(this, false) {
            private String mComposing = "";

            /** Some keyboards rewrite the word while typing: send only what changed. */
            private void replace(String text) {
                int same = 0;
                int max = Math.min(text.length(), mComposing.length());
                while (same < max && text.charAt(same) == mComposing.charAt(same)) same++;
                if (mComposing.length() > same) mSink.backspace(mComposing.length() - same);
                if (text.length() > same) mSink.type(text.substring(same));
            }

            @Override
            public boolean setComposingText(CharSequence text, int cursor) {
                replace(text.toString());
                mComposing = text.toString();
                return true;
            }

            @Override
            public boolean commitText(CharSequence text, int cursor) {
                replace(text.toString());
                mComposing = "";
                return true;
            }

            @Override
            public boolean finishComposingText() {
                mComposing = "";
                return true;
            }

            @Override
            public boolean deleteSurroundingText(int before, int after) {
                mSink.backspace(before);
                return true;
            }

            @Override
            public boolean performEditorAction(int action) {
                mSink.type("\n");
                return true;
            }

            @Override
            public boolean sendKeyEvent(KeyEvent event) {
                mSink.key(event);
                return true;
            }
        };
    }
}
