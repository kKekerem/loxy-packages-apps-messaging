package com.android.messaging.ui.conversationlist;

import android.Manifest;
import android.app.Dialog;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.ContactsContract;
import android.provider.Telephony;
import android.telecom.TelecomManager;
import android.telephony.SmsManager;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.appcompat.app.ActionBar;

import com.android.messaging.R;
import com.android.messaging.ui.UIIntents;
import com.android.messaging.util.DebugUtils;
import com.android.messaging.util.Trace;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Loxy UI (One UI 7 + Material 3 Hybrid) Messages App.
 * Fully localized in Turkish ("bizim dilimizde").
 * Connected directly to real Telephony.Sms content provider, ContactsContract,
 * SmsManager, and TelecomManager.
 * Zero mock / fake data.
 */
public class ConversationListActivity extends AbstractConversationListActivity {

    private boolean isDark;
    private int bgPage;
    private int bgCard;
    private int bgPill;
    private int textPrimary;
    private int textSecondary;
    private final int accentBlue = 0xFF387AFF;

    private TextView subtitleView;
    private LinearLayout threadListContainer;
    private EditText searchInput;
    private String currentSearchQuery = "";
    private int currentFilterIndex = 0; // 0: T\u00fcm\u00fc, 1: Okunmam\u0131\u015f, 2: Ki\u015fisel, 3: Onay Kodlar\u0131

    private static class ChatMessage {
        final String text;
        final String time;
        final boolean outgoing;

        ChatMessage(String text, String time, boolean outgoing) {
            this.text = text;
            this.time = time;
            this.outgoing = outgoing;
        }
    }

    private static class ThreadItem {
        long threadId;
        final String sender;
        final String handle;
        String preview;
        String time;
        int unreadCount;
        final int badgeColor;
        final List<ChatMessage> messages = new ArrayList<>();

        ThreadItem(long threadId, String sender, String handle, String preview, String time, int unreadCount, int badgeColor) {
            this.threadId = threadId;
            this.sender = sender;
            this.handle = handle;
            this.preview = preview;
            this.time = time;
            this.unreadCount = unreadCount;
            this.badgeColor = badgeColor;
        }
    }

    private final List<ThreadItem> allThreads = new ArrayList<>();

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        Trace.beginSection("ConversationListActivity.onCreate");
        super.onCreate(savedInstanceState);

        int uiMode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        isDark = (uiMode == Configuration.UI_MODE_NIGHT_YES);

        bgPage = isDark ? 0xFF0D0E12 : 0xFFF2F2F7;
        bgCard = isDark ? 0xFF171922 : 0xFFFFFFFF;
        bgPill = isDark ? 0xFF232634 : 0xFFE6E8F0;
        textPrimary = isDark ? 0xFFF4F6FB : 0xFF111318;
        textSecondary = isDark ? 0xFF949AB1 : 0xFF63687A;

        Window window = getWindow();
        if (window != null) {
            window.setStatusBarColor(bgPage);
            window.setNavigationBarColor(bgPage);
            int flags = window.getDecorView().getSystemUiVisibility();
            if (!isDark) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            } else {
                flags &= ~(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            }
            window.getDecorView().setSystemUiVisibility(flags);
        }

        checkAndRequestPermissions();
        loadRealThreads();
        buildLoxyMessagesHome();

        Trace.endSection();
        invalidateActionBar();
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadRealThreads();
        populateThreadRows();
    }

    private void checkAndRequestPermissions() {
        String[] permissions = {
            Manifest.permission.READ_SMS,
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_CONTACTS
        };
        List<String> needed = new ArrayList<>();
        for (String perm : permissions) {
            if (checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
                needed.add(perm);
            }
        }
        if (!needed.isEmpty()) {
            requestPermissions(needed.toArray(new String[0]), 101);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        loadRealThreads();
        populateThreadRows();
    }

    private void loadRealThreads() {
        allThreads.clear();
        try {
            Uri uri = Telephony.Sms.CONTENT_URI;
            String[] projection = new String[]{
                Telephony.Sms._ID,
                Telephony.Sms.THREAD_ID,
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.DATE,
                Telephony.Sms.READ,
                Telephony.Sms.TYPE
            };
            Cursor cursor = getContentResolver().query(
                uri,
                projection,
                null,
                null,
                Telephony.Sms.DATE + " DESC"
            );

            if (cursor != null) {
                Map<Long, ThreadItem> threadMap = new LinkedHashMap<>();
                int colThreadId = cursor.getColumnIndex(Telephony.Sms.THREAD_ID);
                int colAddress = cursor.getColumnIndex(Telephony.Sms.ADDRESS);
                int colBody = cursor.getColumnIndex(Telephony.Sms.BODY);
                int colDate = cursor.getColumnIndex(Telephony.Sms.DATE);
                int colRead = cursor.getColumnIndex(Telephony.Sms.READ);
                int colType = cursor.getColumnIndex(Telephony.Sms.TYPE);

                int[] palette = {0xFF387AFF, 0xFF18C96E, 0xFF9C5CFF, 0xFF00C4CC, 0xFFFF4D94, 0xFFFF9500};

                while (cursor.moveToNext()) {
                    long threadId = cursor.getLong(colThreadId);
                    String address = cursor.getString(colAddress);
                    String body = cursor.getString(colBody);
                    long dateMs = cursor.getLong(colDate);
                    int read = cursor.getInt(colRead);
                    int type = cursor.getInt(colType);

                    if (address == null) address = "";
                    if (body == null) body = "";

                    if (threadId <= 0) {
                        threadId = Math.abs(address.hashCode());
                    }

                    ThreadItem item = threadMap.get(threadId);
                    if (item == null) {
                        String contactName = resolveContactName(address);
                        String displaySender = !TextUtils.isEmpty(contactName) ? contactName : (!TextUtils.isEmpty(address) ? address : "Bilinmeyen Numara");
                        String formattedTime = formatTimestamp(dateMs);
                        int badgeColor = palette[Math.abs((int) threadId) % palette.length];

                        item = new ThreadItem(threadId, displaySender, address, body, formattedTime, (read == 0 ? 1 : 0), badgeColor);
                        threadMap.put(threadId, item);
                    } else {
                        if (read == 0) {
                            item.unreadCount++;
                        }
                    }
                }
                cursor.close();
                allThreads.addAll(threadMap.values());
            }
        } catch (Exception e) {
            android.util.Log.e("LoxyMessaging", "Failed to query SMS content provider", e);
        }
    }

    private void loadThreadMessages(ThreadItem thread) {
        thread.messages.clear();
        try {
            Uri uri = Telephony.Sms.CONTENT_URI;
            String selection = Telephony.Sms.THREAD_ID + " = ? OR " + Telephony.Sms.ADDRESS + " = ?";
            String[] selectionArgs = new String[]{ String.valueOf(thread.threadId), thread.handle };
            Cursor cursor = getContentResolver().query(
                uri,
                new String[]{
                    Telephony.Sms._ID,
                    Telephony.Sms.BODY,
                    Telephony.Sms.DATE,
                    Telephony.Sms.TYPE
                },
                selection,
                selectionArgs,
                Telephony.Sms.DATE + " ASC"
            );

            if (cursor != null) {
                int colBody = cursor.getColumnIndex(Telephony.Sms.BODY);
                int colDate = cursor.getColumnIndex(Telephony.Sms.DATE);
                int colType = cursor.getColumnIndex(Telephony.Sms.TYPE);

                while (cursor.moveToNext()) {
                    String body = cursor.getString(colBody);
                    long dateMs = cursor.getLong(colDate);
                    int type = cursor.getInt(colType);

                    boolean outgoing = (type == Telephony.Sms.MESSAGE_TYPE_SENT || type == 2);
                    thread.messages.add(new ChatMessage(body != null ? body : "", formatTimestamp(dateMs), outgoing));
                }
                cursor.close();
            }
        } catch (Exception e) {
            android.util.Log.e("LoxyMessaging", "Failed to query thread messages", e);
        }
    }

    private String resolveContactName(String phoneNumber) {
        if (TextUtils.isEmpty(phoneNumber)) return "";
        try {
            Uri uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(phoneNumber));
            Cursor c = getContentResolver().query(uri, new String[]{ ContactsContract.PhoneLookup.DISPLAY_NAME }, null, null, null);
            if (c != null) {
                try {
                    if (c.moveToFirst()) {
                        return c.getString(0);
                    }
                } finally {
                    c.close();
                }
            }
        } catch (Exception ignored) {}
        return "";
    }

    private String formatTimestamp(long dateMs) {
        if (dateMs <= 0) return "";
        long now = System.currentTimeMillis();
        long diff = now - dateMs;
        if (diff < 86400000L && new Date(now).getDay() == new Date(dateMs).getDay()) {
            return new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date(dateMs));
        } else if (diff < 172800000L) {
            return "D\u00fcn";
        } else {
            return new SimpleDateFormat("d MMM", new Locale("tr", "TR")).format(new Date(dateMs));
        }
    }

    private void sendRealSms(String recipient, String messageText) {
        if (TextUtils.isEmpty(recipient) || TextUtils.isEmpty(messageText)) return;
        try {
            SmsManager smsManager = getSystemService(SmsManager.class);
            if (smsManager == null) {
                smsManager = SmsManager.getDefault();
            }
            smsManager.sendTextMessage(recipient, null, messageText, null, null);

            // Record sent SMS in provider
            ContentValues values = new ContentValues();
            values.put(Telephony.Sms.ADDRESS, recipient);
            values.put(Telephony.Sms.BODY, messageText);
            values.put(Telephony.Sms.DATE, System.currentTimeMillis());
            values.put(Telephony.Sms.READ, 1);
            values.put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_SENT);
            getContentResolver().insert(Telephony.Sms.Sent.CONTENT_URI, values);

            Toast.makeText(this, "Mesaj g\u00f6nderildi", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            android.util.Log.e("LoxyMessaging", "Error sending SMS", e);
            Toast.makeText(this, "Mesaj g\u00f6nderilemedi: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void buildLoxyMessagesHome() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(bgPage);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        sv.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout mainCol = new LinearLayout(this);
        mainCol.setOrientation(LinearLayout.VERTICAL);
        mainCol.setPadding(dp(20), dp(44), dp(20), dp(100));

        // One UI 7 Roomy Collapsible Header
        TextView headerTitle = new TextView(this);
        headerTitle.setText("Mesajlar");
        headerTitle.setTextColor(textPrimary);
        headerTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34);
        headerTitle.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        headerTitle.setPadding(0, dp(12), 0, dp(2));
        mainCol.addView(headerTitle);

        subtitleView = new TextView(this);
        subtitleView.setTextColor(textSecondary);
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        subtitleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        subtitleView.setPadding(0, dp(4), 0, dp(18));
        mainCol.addView(subtitleView);

        // One UI 7 Pill Search Bar
        LinearLayout searchPill = new LinearLayout(this);
        searchPill.setOrientation(LinearLayout.HORIZONTAL);
        searchPill.setGravity(Gravity.CENTER_VERTICAL);
        searchPill.setPadding(dp(18), dp(4), dp(18), dp(4));
        searchPill.setBackground(roundRect(bgCard, dp(26), isDark ? 0x18FFFFFF : 0x10000000));
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spLp.bottomMargin = dp(18);
        searchPill.setLayoutParams(spLp);

        TextView searchIcon = new TextView(this);
        searchIcon.setText("\uD83D\uDD0D");
        searchIcon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        searchIcon.setPadding(0, 0, dp(10), 0);
        searchPill.addView(searchIcon);

        searchInput = new EditText(this);
        searchInput.setHint("Mesajlarda ve ki\u015filerde ara...");
        searchInput.setHintTextColor(textSecondary);
        searchInput.setTextColor(textPrimary);
        searchInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        searchInput.setBackground(null);
        searchInput.setSingleLine(true);
        LinearLayout.LayoutParams sInLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        searchInput.setLayoutParams(sInLp);
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                currentSearchQuery = s != null ? s.toString().trim() : "";
                populateThreadRows();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        searchPill.addView(searchInput);
        mainCol.addView(searchPill);

        // Category Filter Pills
        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setPadding(0, 0, 0, dp(14));
        final String[] filters = {"T\u00fcm\u00fc", "Okunmam\u0131\u015f", "Ki\u015fisel", "Onay Kodlar\u0131"};
        final List<TextView> filterViews = new ArrayList<>();
        for (int i = 0; i < filters.length; i++) {
            final int fIdx = i;
            TextView fp = new TextView(this);
            fp.setText(filters[i]);
            fp.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            fp.setPadding(dp(16), dp(8), dp(16), dp(8));
            if (i == 0) {
                fp.setTextColor(Color.WHITE);
                fp.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                fp.setBackground(roundRect(accentBlue, dp(20), 0));
            } else {
                fp.setTextColor(textSecondary);
                fp.setBackground(roundRect(bgCard, dp(20), isDark ? 0x16FFFFFF : 0x0E000000));
            }
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            flp.rightMargin = dp(8);
            fp.setLayoutParams(flp);
            fp.setOnClickListener(v -> {
                hapticTick();
                currentFilterIndex = fIdx;
                for (int j = 0; j < filterViews.size(); j++) {
                    TextView tv = filterViews.get(j);
                    if (j == currentFilterIndex) {
                        tv.setTextColor(Color.WHITE);
                        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                        tv.setBackground(roundRect(accentBlue, dp(20), 0));
                    } else {
                        tv.setTextColor(textSecondary);
                        tv.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
                        tv.setBackground(roundRect(bgCard, dp(20), isDark ? 0x16FFFFFF : 0x0E000000));
                    }
                }
                populateThreadRows();
            });
            filterViews.add(fp);
            filterRow.addView(fp);
        }
        mainCol.addView(filterRow);

        // 24dp Squircle Grouped Conversation Card
        threadListContainer = new LinearLayout(this);
        threadListContainer.setOrientation(LinearLayout.VERTICAL);
        threadListContainer.setBackground(roundRect(bgCard, dp(24), isDark ? 0x18FFFFFF : 0x10000000));
        threadListContainer.setPadding(dp(6), dp(8), dp(6), dp(8));
        mainCol.addView(threadListContainer);

        sv.addView(mainCol);
        root.addView(sv);

        // Floating One UI 7 Pill Compose Button
        LinearLayout fab = new LinearLayout(this);
        fab.setOrientation(LinearLayout.HORIZONTAL);
        fab.setGravity(Gravity.CENTER);
        fab.setPadding(dp(22), dp(15), dp(22), dp(15));
        fab.setBackground(roundRect(accentBlue, dp(28), 0x44FFFFFF));
        FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fabLp.gravity = Gravity.BOTTOM | Gravity.END;
        fabLp.rightMargin = dp(24);
        fabLp.bottomMargin = dp(28);
        fab.setLayoutParams(fabLp);

        TextView fabTxt = new TextView(this);
        fabTxt.setText("\u270E   Yeni Mesaj");
        fabTxt.setTextColor(Color.WHITE);
        fabTxt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        fabTxt.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        fab.addView(fabTxt);

        fab.setOnClickListener(v -> {
            hapticClick();
            showNewMessageDialog();
        });
        root.addView(fab);

        setContentView(root);
        populateThreadRows();
    }

    private void populateThreadRows() {
        if (threadListContainer == null) return;
        threadListContainer.removeAllViews();

        List<ThreadItem> filtered = new ArrayList<>();
        String q = currentSearchQuery.toLowerCase(Locale.getDefault());

        for (ThreadItem t : allThreads) {
            if (currentFilterIndex == 1 && t.unreadCount == 0) continue;
            if (!TextUtils.isEmpty(q)) {
                boolean matchSender = t.sender != null && t.sender.toLowerCase(Locale.getDefault()).contains(q);
                boolean matchHandle = t.handle != null && t.handle.toLowerCase(Locale.getDefault()).contains(q);
                boolean matchPreview = t.preview != null && t.preview.toLowerCase(Locale.getDefault()).contains(q);
                if (!matchSender && !matchHandle && !matchPreview) continue;
            }
            filtered.add(t);
        }

        if (subtitleView != null) {
            subtitleView.setText(allThreads.isEmpty() ? "Hen\u00fcz mesaj yok" : (allThreads.size() + " sohbet"));
        }

        if (filtered.isEmpty()) {
            LinearLayout emptyWrap = new LinearLayout(this);
            emptyWrap.setOrientation(LinearLayout.VERTICAL);
            emptyWrap.setGravity(Gravity.CENTER);
            emptyWrap.setPadding(dp(24), dp(48), dp(24), dp(48));

            TextView icon = new TextView(this);
            icon.setText("\u2709");
            icon.setTextSize(TypedValue.COMPLEX_UNIT_SP, 36);
            icon.setTextColor(accentBlue);
            icon.setGravity(Gravity.CENTER);
            icon.setBackground(roundRect(accentBlue & 0x1FFFFFFF, dp(32), 0));
            LinearLayout.LayoutParams iLp = new LinearLayout.LayoutParams(dp(64), dp(64));
            iLp.bottomMargin = dp(16);
            emptyWrap.addView(icon, iLp);

            TextView title = new TextView(this);
            title.setText(allThreads.isEmpty() ? "Hen\u00fcz mesaj\u0131n\u0131z yok" : "Araman\u0131zla e\u015fle\u015fen mesaj bulunamad\u0131");
            title.setTextColor(textPrimary);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            title.setGravity(Gravity.CENTER);
            emptyWrap.addView(title);

            TextView subtitle = new TextView(this);
            subtitle.setText(allThreads.isEmpty() ?
                    "Yeni bir sohbet ba\u015flatmak i\u00e7in 'Yeni Mesaj' d\u00fc\u011fmesine dokunun." :
                    "Farkl\u0131 bir arama terimi deneyin.");
            subtitle.setTextColor(textSecondary);
            subtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            subtitle.setGravity(Gravity.CENTER);
            subtitle.setPadding(0, dp(6), 0, 0);
            emptyWrap.addView(subtitle);

            threadListContainer.addView(emptyWrap);
            return;
        }

        for (int i = 0; i < filtered.size(); i++) {
            final ThreadItem item = filtered.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(14), dp(15), dp(14), dp(15));

            // Squircle Avatar
            TextView avatar = new TextView(this);
            String init = "\u2709";
            if (!TextUtils.isEmpty(item.sender)) {
                char firstChar = item.sender.charAt(0);
                if (Character.isLetter(firstChar)) {
                    init = String.valueOf(firstChar).toUpperCase();
                }
            }
            avatar.setText(init);
            avatar.setTextColor(item.badgeColor);
            avatar.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
            avatar.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            avatar.setGravity(Gravity.CENTER);
            avatar.setBackground(roundRect((item.badgeColor & 0x00FFFFFF) | 0x24000000, dp(16), 0));
            LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(dp(48), dp(48));
            avLp.rightMargin = dp(14);
            row.addView(avatar, avLp);

            LinearLayout centerCol = new LinearLayout(this);
            centerCol.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams ccLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            ccLp.rightMargin = dp(12);
            centerCol.setLayoutParams(ccLp);

            TextView senderTv = new TextView(this);
            senderTv.setText(item.sender);
            senderTv.setTextColor(textPrimary);
            senderTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            senderTv.setTypeface(Typeface.create("sans-serif-medium",
                    item.unreadCount > 0 ? Typeface.BOLD : Typeface.NORMAL));
            centerCol.addView(senderTv);

            TextView prevTv = new TextView(this);
            prevTv.setText(item.preview);
            prevTv.setTextColor(item.unreadCount > 0 ? textPrimary : textSecondary);
            prevTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            prevTv.setSingleLine(true);
            prevTv.setEllipsize(TextUtils.TruncateAt.END);
            prevTv.setPadding(0, dp(2), 0, 0);
            centerCol.addView(prevTv);

            row.addView(centerCol);

            LinearLayout rightCol = new LinearLayout(this);
            rightCol.setOrientation(LinearLayout.VERTICAL);
            rightCol.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams rcLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rightCol.setLayoutParams(rcLp);

            TextView timeTv = new TextView(this);
            timeTv.setText(item.time);
            timeTv.setTextColor(item.unreadCount > 0 ? accentBlue : textSecondary);
            timeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            timeTv.setSingleLine(true);
            rightCol.addView(timeTv);

            if (item.unreadCount > 0) {
                TextView badge = new TextView(this);
                badge.setText(String.valueOf(item.unreadCount));
                badge.setTextColor(Color.WHITE);
                badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                badge.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
                badge.setGravity(Gravity.CENTER);
                badge.setBackground(roundRect(accentBlue, dp(12), 0));
                LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(dp(22), dp(22));
                bLp.gravity = Gravity.END;
                bLp.topMargin = dp(5);
                rightCol.addView(badge, bLp);
            }

            row.addView(rightCol);

            row.setOnClickListener(v -> {
                hapticTick();
                item.unreadCount = 0;
                populateThreadRows();
                openConversationDialog(item);
            });

            threadListContainer.addView(row);
        }
    }

    private void showNewMessageDialog() {
        final Dialog dialog = new Dialog(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(24), dp(24), dp(24), dp(24));
        content.setBackground(roundRect(bgCard, dp(24), isDark ? 0x22FFFFFF : 0x14000000));

        TextView title = new TextView(this);
        title.setText("Yeni Mesaj");
        title.setTextColor(textPrimary);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        content.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Yeni bir SMS veya RCS mesaj\u0131 g\u00f6nderin");
        sub.setTextColor(textSecondary);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        sub.setPadding(0, dp(4), 0, dp(16));
        content.addView(sub);

        final EditText recipientIn = new EditText(this);
        recipientIn.setHint("Al\u0131c\u0131 (Telefon Numaras\u0131 veya Ki\u015fi)");
        recipientIn.setHintTextColor(textSecondary);
        recipientIn.setTextColor(textPrimary);
        recipientIn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        recipientIn.setPadding(dp(16), dp(12), dp(16), dp(12));
        recipientIn.setBackground(roundRect(bgPage, dp(16), isDark ? 0x22FFFFFF : 0x14000000));
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rLp.bottomMargin = dp(12);
        recipientIn.setLayoutParams(rLp);
        content.addView(recipientIn);

        final EditText bodyIn = new EditText(this);
        bodyIn.setHint("Mesaj\u0131n\u0131z...");
        bodyIn.setHintTextColor(textSecondary);
        bodyIn.setTextColor(textPrimary);
        bodyIn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        bodyIn.setPadding(dp(16), dp(12), dp(16), dp(12));
        bodyIn.setMinLines(3);
        bodyIn.setGravity(Gravity.TOP | Gravity.START);
        bodyIn.setBackground(roundRect(bgPage, dp(16), isDark ? 0x22FFFFFF : 0x14000000));
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.bottomMargin = dp(20);
        bodyIn.setLayoutParams(bLp);
        content.addView(bodyIn);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.END);

        TextView cancelBtn = new TextView(this);
        cancelBtn.setText("\u0130ptal");
        cancelBtn.setTextColor(textSecondary);
        cancelBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        cancelBtn.setPadding(dp(18), dp(10), dp(18), dp(10));
        cancelBtn.setOnClickListener(v -> dialog.dismiss());
        btnRow.addView(cancelBtn);

        TextView sendBtn = new TextView(this);
        sendBtn.setText("G\u00f6nder");
        sendBtn.setTextColor(Color.WHITE);
        sendBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        sendBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        sendBtn.setPadding(dp(22), dp(10), dp(22), dp(10));
        sendBtn.setBackground(roundRect(accentBlue, dp(18), 0));
        sendBtn.setOnClickListener(v -> {
            String recip = recipientIn.getText().toString().trim();
            String msg = bodyIn.getText().toString().trim();
            if (TextUtils.isEmpty(recip)) {
                Toast.makeText(this, "L\u00fctfen bir al\u0131c\u0131 belirtin", Toast.LENGTH_SHORT).show();
                return;
            }
            if (TextUtils.isEmpty(msg)) {
                Toast.makeText(this, "L\u00fctfen bir mesaj yaz\u0131n", Toast.LENGTH_SHORT).show();
                return;
            }
            dialog.dismiss();
            sendRealSms(recip, msg);
            loadRealThreads();
            populateThreadRows();

            for (ThreadItem t : allThreads) {
                if (t.handle.equals(recip) || t.sender.equals(recip)) {
                    openConversationDialog(t);
                    return;
                }
            }
        });
        btnRow.addView(sendBtn);
        content.addView(btnRow);

        dialog.setContentView(content);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }
        dialog.show();
    }

    private void openConversationDialog(final ThreadItem thread) {
        loadThreadMessages(thread);

        final Dialog chatDialog = new Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(bgPage);
        root.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Top One UI 7 Header Bar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(16), dp(36), dp(16), dp(14));
        topBar.setBackgroundColor(bgCard);

        TextView backBtn = new TextView(this);
        backBtn.setText("\u2039");
        backBtn.setTextColor(textPrimary);
        backBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        backBtn.setGravity(Gravity.CENTER);
        backBtn.setPadding(dp(12), 0, dp(16), 0);
        backBtn.setOnClickListener(v -> {
            hapticTick();
            chatDialog.dismiss();
        });
        topBar.addView(backBtn);

        TextView avatar = new TextView(this);
        String init = (!TextUtils.isEmpty(thread.sender) ? thread.sender.substring(0, 1) : "\u2709").toUpperCase();
        avatar.setText(init);
        avatar.setTextColor(thread.badgeColor);
        avatar.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        avatar.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(roundRect((thread.badgeColor & 0x00FFFFFF) | 0x24000000, dp(14), 0));
        LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(dp(40), dp(40));
        avLp.rightMargin = dp(12);
        topBar.addView(avatar, avLp);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        titleCol.setLayoutParams(tcLp);

        TextView nameTv = new TextView(this);
        nameTv.setText(thread.sender);
        nameTv.setTextColor(textPrimary);
        nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        nameTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        titleCol.addView(nameTv);

        TextView handleTv = new TextView(this);
        handleTv.setText(thread.handle + " \u2022 SMS / RCS");
        handleTv.setTextColor(textSecondary);
        handleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        titleCol.addView(handleTv);

        topBar.addView(titleCol);

        // Direct Call Button
        TextView callBtn = new TextView(this);
        callBtn.setText("\uD83D\uDCDE");
        callBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        callBtn.setGravity(Gravity.CENTER);
        callBtn.setPadding(dp(12), dp(8), dp(12), dp(8));
        callBtn.setBackground(roundRect(bgPill, dp(16), 0));
        callBtn.setOnClickListener(v -> {
            hapticClick();
            if (!TextUtils.isEmpty(thread.handle)) {
                try {
                    TelecomManager tm = getSystemService(TelecomManager.class);
                    if (tm != null && checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
                        tm.placeCall(Uri.parse("tel:" + Uri.encode(thread.handle)), null);
                    } else {
                        startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(thread.handle))));
                    }
                } catch (Exception e) {
                    startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(thread.handle))));
                }
            }
        });
        topBar.addView(callBtn);

        root.addView(topBar);

        // Messages ScrollView
        final ScrollView msgScroll = new ScrollView(this);
        LinearLayout.LayoutParams msLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        msgScroll.setLayoutParams(msLp);

        final LinearLayout msgList = new LinearLayout(this);
        msgList.setOrientation(LinearLayout.VERTICAL);
        msgList.setPadding(dp(16), dp(18), dp(16), dp(18));
        msgScroll.addView(msgList);
        root.addView(msgScroll);

        final Runnable renderMessages = () -> {
            msgList.removeAllViews();
            for (ChatMessage m : thread.messages) {
                LinearLayout bubbleWrap = new LinearLayout(this);
                bubbleWrap.setOrientation(LinearLayout.VERTICAL);
                bubbleWrap.setGravity(m.outgoing ? Gravity.END : Gravity.START);
                LinearLayout.LayoutParams bwLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                bwLp.bottomMargin = dp(10);
                bubbleWrap.setLayoutParams(bwLp);

                TextView bubble = new TextView(this);
                bubble.setText(m.text);
                bubble.setTextColor(m.outgoing ? Color.WHITE : textPrimary);
                bubble.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                bubble.setPadding(dp(16), dp(12), dp(16), dp(12));
                bubble.setMaxWidth(dp(280));
                bubble.setBackground(roundRect(
                        m.outgoing ? accentBlue : bgCard,
                        dp(22),
                        m.outgoing ? 0 : (isDark ? 0x18FFFFFF : 0x10000000)
                ));
                bubbleWrap.addView(bubble);

                TextView time = new TextView(this);
                time.setText(m.time);
                time.setTextColor(textSecondary);
                time.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                time.setPadding(dp(8), dp(3), dp(8), 0);
                bubbleWrap.addView(time);

                msgList.addView(bubbleWrap);
            }
            msgScroll.post(() -> msgScroll.fullScroll(View.FOCUS_DOWN));
        };
        renderMessages.run();

        // Bottom One UI 7 Pill Composer Bar
        LinearLayout composerWrap = new LinearLayout(this);
        composerWrap.setOrientation(LinearLayout.HORIZONTAL);
        composerWrap.setGravity(Gravity.CENTER_VERTICAL);
        composerWrap.setPadding(dp(14), dp(10), dp(14), dp(20));
        composerWrap.setBackgroundColor(bgPage);

        final EditText input = new EditText(this);
        input.setHint("Loxy mesaj\u0131 yaz\u0131n...");
        input.setHintTextColor(textSecondary);
        input.setTextColor(textPrimary);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        input.setPadding(dp(18), dp(12), dp(18), dp(12));
        input.setBackground(roundRect(bgCard, dp(24), isDark ? 0x22FFFFFF : 0x14000000));
        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        inLp.rightMargin = dp(10);
        composerWrap.addView(input, inLp);

        TextView sendBtn = new TextView(this);
        sendBtn.setText("\u27A4");
        sendBtn.setTextColor(Color.WHITE);
        sendBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        sendBtn.setGravity(Gravity.CENTER);
        sendBtn.setBackground(roundRect(accentBlue, dp(24), 0));
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(dp(48), dp(48));
        sendBtn.setOnClickListener(v -> {
            String txt = input.getText().toString().trim();
            if (!TextUtils.isEmpty(txt)) {
                hapticClick();
                sendRealSms(thread.handle, txt);
                thread.messages.add(new ChatMessage(txt, "\u015eimdi \u2022 G\u00f6nderildi", true));
                thread.preview = txt;
                thread.time = "\u015eimdi";
                input.setText("");
                renderMessages.run();
                populateThreadRows();
            }
        });
        composerWrap.addView(sendBtn, sbLp);

        root.addView(composerWrap);
        chatDialog.setContentView(root);
        chatDialog.show();
    }

    @Override
    protected void updateActionBar(final ActionBar actionBar) {
        if (actionBar != null) {
            actionBar.hide();
        }
    }

    private GradientDrawable roundRect(int fillColor, int radiusPx, int strokeColor) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.RECTANGLE);
        gd.setCornerRadius(radiusPx);
        gd.setColor(fillColor);
        if (strokeColor != 0) {
            gd.setStroke(dp(1), strokeColor);
        }
        return gd;
    }

    private int dp(float value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }

    private void hapticTick() {
        try {
            Vibrator vib = getSystemService(Vibrator.class);
            if (vib != null) {
                vib.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK));
            }
        } catch (Throwable ignored) {}
    }

    private void hapticClick() {
        try {
            Vibrator vib = getSystemService(Vibrator.class);
            if (vib != null) {
                vib.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK));
            }
        } catch (Throwable ignored) {}
    }

    @Override
    public void onActionBarHome() {
        exitMultiSelectState();
    }

    public void onActionBarStartNewConversation() {
        UIIntents.get().launchCreateNewConversationActivity(this, null);
    }

    public void onActionBarSettings() {
        UIIntents.get().launchSettingsActivity(this);
    }

    public void onActionBarBlockedParticipants() {
        UIIntents.get().launchBlockedParticipantsActivity(this);
    }

    public void onActionBarArchived() {
        UIIntents.get().launchArchivedConversationsActivity(this);
    }

    @Override
    public boolean isSwipeAnimatable() {
        return false;
    }
}
