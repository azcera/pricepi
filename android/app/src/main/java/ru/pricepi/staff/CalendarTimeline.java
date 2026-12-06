package ru.pricepi.staff;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.HorizontalScrollView;
import android.widget.TextView;

import androidx.core.graphics.ColorUtils;
import androidx.core.view.ViewCompat;
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat;
import androidx.customview.widget.ExploreByTouchHelper;

import org.json.JSONObject;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import static ru.pricepi.staff.StaffApi.text;

final class CalendarTimeline extends View {
    record Row(JSONObject trailer, int top, int height) {}
    private record Header(String weekday, String number, int fill, int color) {}
    private record Booking(int first, int end, JSONObject order, int fill, StaticLayout label) {}

    private static final float INACTIVE_ALPHA = .4f;
    private final Ui ui;
    private final LocalDate origin;
    private final int dayCount;
    private final int columnWidth;
    private final int headerHeight;
    private final Header[] headers;
    private final List<Row> rows;
    private final Booking[][] bookings;
    private final BiConsumer<JSONObject, LocalDate> selectDate;
    private final Consumer<JSONObject> openOrder;
    private final Paint shapes = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint type = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint paidType = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint unpaidType = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Rect visible = new Rect();
    private final TimelineAccess access;
    private final GestureDetector taps;
    private final int side;
    private final int gutter;
    private final int radius;
    private final int bookingStroke;
    private final int labelPadding;
    private final int inactiveFill;
    private final int inactiveStroke;
    private final int inactiveText;
    private final float textCenter;
    private int scrollX;
    private int viewportWidth;
    private int selectionTrailer;
    private int selectionDay = -1;

    CalendarTimeline(MainActivity app, LocalDate origin, int dayCount, int columnWidth, int headerHeight,
                     int height, List<Row> rows, BiConsumer<JSONObject, LocalDate> selectDate,
                     Consumer<JSONObject> openOrder) {
        super(app);
        ui = app.ui;
        this.origin = origin;
        this.dayCount = dayCount;
        this.columnWidth = columnWidth;
        this.headerHeight = headerHeight;
        this.rows = rows;
        this.selectDate = selectDate;
        this.openOrder = openOrder;
        side = ui.dp(1);
        gutter = ui.dp(2);
        radius = ui.dp(7);
        bookingStroke = ui.dp(3);
        labelPadding = ui.dp(4);
        inactiveFill = ColorUtils.blendARGB(ui.page, ui.surface, INACTIVE_ALPHA);
        inactiveStroke = ColorUtils.blendARGB(ui.page, ui.line, INACTIVE_ALPHA);
        inactiveText = ColorUtils.blendARGB(ui.page, ui.ink, INACTIVE_ALPHA);
        setMinimumWidth(columnWidth * dayCount);
        setMinimumHeight(height);
        styleText(type, ui.ink);
        styleText(paidType, ui.green);
        styleText(unpaidType, ui.red);
        type.setTextAlign(Paint.Align.CENTER);
        textCenter = (type.ascent() + type.descent()) / 2;
        headers = new Header[dayCount];
        LocalDate today = BookingRules.today();
        for (int day = 0; day < dayCount; day++) {
            LocalDate date = origin.plusDays(day);
            int color = date.equals(today) ? ui.green : CalendarGrid.weekend(date) ? ui.red : ui.ink;
            headers[day] = new Header(CalendarGrid.DAYS[date.getDayOfWeek().getValue() - 1],
                Integer.toString(date.getDayOfMonth()), CalendarGrid.background(ui, date), color);
        }
        bookings = index(app.orders);
        access = new TimelineAccess();
        ViewCompat.setAccessibilityDelegate(this, access);
        taps = new GestureDetector(app, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent event) { return true; }

            @Override public boolean onSingleTapUp(MotionEvent event) {
                int id = access.getVirtualViewAt(event.getX(), event.getY());
                if (!activate(id)) return false;
                performClick();
                return true;
            }
        });
    }

    private void styleText(TextPaint paint, int color) {
        paint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12, getResources().getDisplayMetrics()));
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        paint.setColor(color);
    }

    private Booking[][] index(List<JSONObject> orders) {
        Map<Integer, List<JSONObject>> byTrailer = new HashMap<>();
        for (JSONObject order : orders) {
            if (OrderScreens.occupies(order)) {
                byTrailer.computeIfAbsent(order.optInt("trailer_id"), ignored -> new ArrayList<>()).add(order);
            }
        }

        Booking[][] result = new Booking[rows.size()][];
        for (int row = 0; row < rows.size(); row++) {
            JSONObject trailer = rows.get(row).trailer();
            if (trailer == null) continue;
            List<JSONObject> items = byTrailer.getOrDefault(trailer.optInt("id"), List.of());
            int[] days = new int[dayCount];
            for (int i = 0; i < items.size(); i++) {
                JSONObject order = items.get(i);
                int first = Math.max(0, dayIndex(OrderScreens.occupiedStart(order)));
                int end = Math.min(dayCount, dayIndex(OrderScreens.occupiedEnd(order)) + 1);
                for (int day = first; day < end; day++) {
                    if (days[day] == 0) days[day] = i + 1;
                }
            }

            // A booking's bounds are fixed across the entire timeline, regardless of what is visible.
            Booking[] booked = result[row] = new Booking[dayCount];
            for (int first = 0; first < dayCount;) {
                int end = BookingRules.calendarRunEnd(days, first);
                if (days[first] != 0) {
                    JSONObject order = items.get(days[first] - 1);
                    boolean paid = OrderScreens.paid(order);
                    int fill = paid ? (ui.dark ? 0xFF233A30 : 0xFFE8F3EB) : (ui.dark ? 0xFF3F2D30 : 0xFFF8E9E8);
                    boolean single = end - first == 1;
                    String name = single ? text(order, "first_name") : OrderScreens.customer(order);
                    int width = columnWidth * (single ? 1 : 2) - 2 * (side + labelPadding);
                    StaticLayout label = StaticLayout.Builder.obtain(name, 0, name.length(), paid ? paidType : unpaidType, width)
                        .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(false)
                        .setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).build();
                    Arrays.fill(booked, first, end, new Booking(first, end, order, fill, label));
                }
                first = end;
            }
        }
        return result;
    }

    void setViewport(int x, int width) {
        scrollX = x;
        viewportWidth = width;
        invalidate();
    }

    void setSelection(int trailer, LocalDate day) {
        selectionTrailer = trailer;
        selectionDay = day == null ? -1 : dayIndex(day);
        invalidate();
        access.invalidateRoot();
    }

    @Override protected void onDraw(Canvas canvas) {
        if (viewportWidth == 0) return;
        int first = scrollX / columnWidth;
        int last = Math.min(dayCount - 1, (scrollX + viewportWidth) / columnWidth);
        for (int day = first; day <= last; day++) {
            Header header = headers[day];
            float left = day * columnWidth + side;
            float right = left + columnWidth - 2 * side;
            box(canvas, left, gutter, right, headerHeight, header.fill(), ui.line, side);
            drawCentered(canvas, header.weekday(), (left + right) / 2, headerHeight * .31f, header.color());
            drawCentered(canvas, header.number(), (left + right) / 2, headerHeight * .70f, header.color());
        }

        for (int index = 0; index < rows.size(); index++) {
            Row row = rows.get(index);
            if (row.trailer() == null) continue;
            int id = row.trailer().optInt("id");
            Booking[] days = bookings[index];
            for (int day = first; day <= last;) {
                Booking booking = days[day];
                if (booking == null) {
                    drawFree(canvas, row, id, day);
                    day++;
                } else {
                    drawBooking(canvas, row, booking);
                    day = booking.end();
                }
            }
        }
    }

    private void drawFree(Canvas canvas, Row row, int trailer, int day) {
        boolean selected = selectionDay == day && selectionTrailer == trailer;
        boolean enabled = selectionDay < 0 || selectionTrailer == trailer;
        int fill = selected ? ui.tint : ui.surface;
        int border = selected ? ui.green : ui.line;
        int color = selected ? ui.green : ui.ink;
        float left = day * columnWidth + side;
        float right = left + columnWidth - 2 * side;
        box(canvas, left, row.top() + gutter, right, row.top() + row.height(),
            enabled ? fill : inactiveFill, enabled ? border : inactiveStroke, side);
        drawCentered(canvas, "+", (left + right) / 2, row.top() + (row.height() + gutter) / 2f,
            enabled ? color : inactiveText);
    }

    private void drawBooking(Canvas canvas, Row row, Booking booking) {
        float left = booking.first() * columnWidth + side;
        float right = booking.end() * columnWidth - side;
        int top = row.top() + gutter;
        int bottom = row.top() + row.height();
        box(canvas, left, top, right, bottom, booking.fill(), booking.label().getPaint().getColor(), bookingStroke);

        float labelLeft = Math.max(left + labelPadding,
            Math.min(scrollX + labelPadding, right - labelPadding - booking.label().getWidth()));
        canvas.save();
        canvas.translate(labelLeft, top + (bottom - top - booking.label().getHeight()) / 2f);
        booking.label().draw(canvas);
        canvas.restore();
    }

    private void box(Canvas canvas, float left, float top, float right, float bottom, int fill, int stroke, int width) {
        shapes.setStyle(Paint.Style.FILL);
        shapes.setColor(fill);
        canvas.drawRoundRect(left, top, right, bottom, radius, radius, shapes);
        shapes.setStyle(Paint.Style.STROKE);
        shapes.setColor(stroke);
        shapes.setStrokeWidth(width);
        float inset = width / 2f;
        canvas.drawRoundRect(left + inset, top + inset, right - inset, bottom - inset, radius, radius, shapes);
    }

    private void drawCentered(Canvas canvas, String value, float x, float y, int color) {
        type.setColor(color);
        canvas.drawText(value, x, y - textCenter, type);
    }

    private int dayIndex(LocalDate day) {
        return (int) ChronoUnit.DAYS.between(origin, day);
    }

    private boolean activate(int id) {
        if (id < dayCount) return false;
        int row = id / dayCount - 1;
        int day = id % dayCount;
        Booking booking = bookings[row][day];
        if (booking != null) {
            playSoundEffect(android.view.SoundEffectConstants.CLICK);
            openOrder.accept(booking.order());
            return true;
        }
        JSONObject trailer = rows.get(row).trailer();
        if (selectionDay >= 0 && trailer.optInt("id") != selectionTrailer) return false;
        playSoundEffect(android.view.SoundEffectConstants.CLICK);
        selectDate.accept(trailer, origin.plusDays(day));
        return true;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        taps.onTouchEvent(event);
        return true;
    }

    @Override public boolean performClick() { return super.performClick(); }

    @Override public boolean dispatchHoverEvent(MotionEvent event) {
        return access.dispatchHoverEvent(event) || super.dispatchHoverEvent(event);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        return access.dispatchKeyEvent(event) || super.dispatchKeyEvent(event);
    }

    @Override protected void onFocusChanged(boolean gain, int direction, Rect previous) {
        super.onFocusChanged(gain, direction, previous);
        if (access != null) access.onFocusChanged(gain, direction, previous);
    }

    private final class TimelineAccess extends ExploreByTouchHelper {
        TimelineAccess() { super(CalendarTimeline.this); }

        @Override protected int getVirtualViewAt(float x, float y) {
            int day = (int) x / columnWidth;
            if (x < 0 || day >= dayCount || y < 0) return INVALID_ID;
            if (y < headerHeight) return day;
            for (int i = 0; i < rows.size(); i++) {
                Row row = rows.get(i);
                if (y < row.top() + row.height()) {
                    if (row.trailer() == null) return INVALID_ID;
                    Booking booking = bookings[i][day];
                    return (i + 1) * dayCount + (booking == null ? day : booking.first());
                }
            }
            return INVALID_ID;
        }

        @Override protected void getVisibleVirtualViews(List<Integer> ids) {
            if (!getLocalVisibleRect(visible)) return;
            int first = visible.left / columnWidth;
            int last = Math.min(dayCount - 1, (visible.right - 1) / columnWidth);
            if (visible.top < headerHeight) {
                for (int day = first; day <= last; day++) ids.add(day);
            }
            for (int i = 0; i < rows.size(); i++) {
                Row row = rows.get(i);
                if (row.trailer() == null || row.top() >= visible.bottom || row.top() + row.height() <= visible.top) continue;
                for (int day = first; day <= last;) {
                    Booking booking = bookings[i][day];
                    ids.add((i + 1) * dayCount + (booking == null ? day : booking.first()));
                    day = booking == null ? day + 1 : booking.end();
                }
            }
        }

        @Override protected void onPopulateNodeForVirtualView(int id, AccessibilityNodeInfoCompat node) {
            int day = id % dayCount;
            LocalDate date = origin.plusDays(day);
            if (id < dayCount) {
                String weekday = CalendarGrid.DAYS[date.getDayOfWeek().getValue() - 1];
                node.setText(weekday + " " + date.getDayOfMonth());
                node.setContentDescription(weekday + ", " + ui.date(date));
                node.setBoundsInParent(new Rect(day * columnWidth, 0, (day + 1) * columnWidth, headerHeight));
                return;
            }
            int index = id / dayCount - 1;
            Row row = rows.get(index);
            Booking booking = bookings[index][day];
            int end = booking == null ? day + 1 : booking.end();
            boolean selected = booking == null && selectionDay == day && selectionTrailer == row.trailer().optInt("id");
            boolean enabled = booking != null || selectionDay < 0 || selectionTrailer == row.trailer().optInt("id");
            String title = booking == null ? (selected ? "Начало брони: " : "Свободный день: ") + ui.date(date) :
                OrderScreens.customer(booking.order()) + ", "
                    + ui.period(OrderScreens.occupiedStart(booking.order()), OrderScreens.occupiedEnd(booking.order()))
                    + ", " + (OrderScreens.paid(booking.order()) ? "оплачено" : "не оплачено");
            node.setClassName(TextView.class.getName());
            node.setContentDescription(title);
            node.setBoundsInParent(new Rect(day * columnWidth, row.top(), end * columnWidth, row.top() + row.height()));
            node.setSelected(selected);
            node.setEnabled(enabled);
            node.setClickable(enabled);
            if (enabled) node.addAction(AccessibilityNodeInfo.ACTION_CLICK);
        }

        @Override protected boolean onPerformActionForVirtualView(int id, int action, android.os.Bundle args) {
            return action == AccessibilityNodeInfo.ACTION_CLICK && activate(id);
        }
    }

    static final class Scroller extends HorizontalScrollView {
        private final int slop;
        private float downX;
        private float downY;
        private boolean directionChosen;
        private boolean vertical;
        private boolean touching;
        private boolean scrolling;
        private Runnable afterScroll;
        private final Runnable settle = () -> {
            if (touching) return;
            scrolling = false;
            Runnable pending = afterScroll;
            afterScroll = null;
            if (pending != null && isAttachedToWindow()) pending.run();
        };

        Scroller(MainActivity app) {
            super(app);
            slop = ViewConfiguration.get(app).getScaledTouchSlop();
        }

        boolean deferRefresh(Runnable refresh) {
            if (!touching && !scrolling) return false;
            afterScroll = refresh;
            return true;
        }

        @Override protected void onScrollChanged(int x, int y, int oldX, int oldY) {
            super.onScrollChanged(x, y, oldX, oldY);
            if (x != oldX) {
                scrolling = true;
                scheduleSettle();
            }
        }

        private void scheduleSettle() {
            removeCallbacks(settle);
            postDelayed(settle, 120);
        }

        @Override protected void onDetachedFromWindow() {
            removeCallbacks(settle);
            afterScroll = null;
            super.onDetachedFromWindow();
        }

        @Override public boolean dispatchTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    touching = true;
                    downX = event.getX();
                    downY = event.getY();
                    directionChosen = false;
                    vertical = false;
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    touching = false;
                    scheduleSettle();
                }
                case MotionEvent.ACTION_MOVE -> {
                    if (!directionChosen) {
                        float dx = Math.abs(event.getX() - downX);
                        float dy = Math.abs(event.getY() - downY);
                        if (Math.max(dx, dy) > slop) {
                            directionChosen = true;
                            vertical = dy > dx;
                            if (vertical) getParent().requestDisallowInterceptTouchEvent(false);
                        }
                    }
                }
                default -> {}
            }
            return super.dispatchTouchEvent(event);
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent event) {
            if (event.getActionMasked() == MotionEvent.ACTION_MOVE && (!directionChosen || vertical)) return false;
            return super.onInterceptTouchEvent(event);
        }
    }
}
