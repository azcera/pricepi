package ru.pricepi.staff;

import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import java.time.LocalDate;
import java.util.function.IntConsumer;

final class CalendarGrid extends FrameLayout {
    static final String[] DAYS = {"Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс"};

    private final IntConsumer swipe;
    private final int slop;
    private final int distance;
    private float downX;
    private float downY;

    CalendarGrid(MainActivity app, LinearLayout parent, LinearLayout table, IntConsumer swipe) {
        super(app);
        this.swipe = swipe;
        slop = ViewConfiguration.get(app).getScaledTouchSlop();
        distance = app.ui.dp(48);
        addView(table, new FrameLayout.LayoutParams(-1, -2));
        parent.addView(this, new LinearLayout.LayoutParams(-1, -2));
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            downX = event.getX();
            downY = event.getY();
        }
        if (event.getActionMasked() == MotionEvent.ACTION_MOVE && horizontal(event, slop)) {
            getParent().requestDisallowInterceptTouchEvent(true);
            return true;
        }
        return super.onInterceptTouchEvent(event);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_MOVE && horizontal(event, slop)) {
            getParent().requestDisallowInterceptTouchEvent(true);
        }
        if (event.getActionMasked() == MotionEvent.ACTION_UP && horizontal(event, distance)) {
            swipe.accept(event.getX() < downX ? 1 : -1);
        }
        return true;
    }

    private boolean horizontal(MotionEvent event, int threshold) {
        float dx = Math.abs(event.getX() - downX);
        return dx > threshold && dx > Math.abs(event.getY() - downY);
    }

    static boolean weekend(LocalDate day) { return day.getDayOfWeek().getValue() >= 6; }

    static int background(Ui ui, LocalDate day) {
        return weekend(day) ? (ui.dark ? 0xFF412B30 : 0xFFFCE8EA) : ui.surface;
    }
}
