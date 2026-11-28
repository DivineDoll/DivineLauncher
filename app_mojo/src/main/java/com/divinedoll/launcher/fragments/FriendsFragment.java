package com.divinedoll.launcher.fragments;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;

import com.divinedoll.launcher.R;
import com.divinedoll.launcher.Tools;
import com.divinedoll.launcher.prefs.LauncherPreferences;
import com.divinedoll.launcher.utils.AccentColor;
import com.divinedoll.launcher.utils.BottomSheet;
import com.divinedoll.launcher.utils.DivineTheme;
import com.divinedoll.launcher.utils.ForkUi;
import com.divinedoll.launcher.utils.NavBar;
import com.divinedoll.launcher.utils.ThemeColors;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Friends list kept on the device. Adding or opening a friend sends you to their Discord profile. */
public class FriendsFragment extends Fragment {
    public static final String TAG = "FriendsFragment";
    private static final String PREF_FRIENDS = "friends_json";
    private static final String PREF_SELF_ID = "discord_self_id";
    private static final String PREF_SELF_NAME = "discord_self_name";

    private LinearLayout mList;

    public static void open(FragmentActivity act) {
        Tools.swapFragment(act, FriendsFragment.class, TAG, null);
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        Context c = requireContext();
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ThemeColors.background());
        root.addView(ForkUi.screenHeader(c, requireActivity(), getString(R.string.fork_friends_title),
                R.drawable.ic_dl_plus, v -> promptAddFriend()));
        ScrollView scroll = new ScrollView(c);
        mList = new LinearLayout(c);
        mList.setOrientation(LinearLayout.VERTICAL);
        mList.setPadding(ForkUi.dp(c, 16), 0, ForkUi.dp(c, 16), ForkUi.dp(c, 24));
        scroll.addView(mList);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        render();
    }

    private static boolean validId(String id) {
        return id != null && id.matches("\\d{15,20}");
    }

    private List<String[]> loadFriends() {
        List<String[]> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(LauncherPreferences.DEFAULT_PREF.getString(PREF_FRIENDS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                out.add(new String[]{o.getString("name"), o.getString("id")});
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private void saveFriends(List<String[]> list) {
        try {
            JSONArray arr = new JSONArray();
            for (String[] f : list) arr.put(new JSONObject().put("name", f[0]).put("id", f[1]));
            LauncherPreferences.DEFAULT_PREF.edit().putString(PREF_FRIENDS, arr.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    private void openProfile(String id) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://discord.com/users/" + id)));
        } catch (ActivityNotFoundException e) {
            Toast.makeText(requireContext(), R.string.fork_friends_no_discord, Toast.LENGTH_LONG).show();
        }
    }

    private void render() {
        Context c = getContext();
        if (c == null || mList == null) return;
        mList.removeAllViews();

        String selfId = LauncherPreferences.DEFAULT_PREF.getString(PREF_SELF_ID, "");
        String selfName = LauncherPreferences.DEFAULT_PREF.getString(PREF_SELF_NAME, "");
        mList.addView(section(c, getString(R.string.fork_friends_you)));
        if (validId(selfId)) {
            mList.addView(row(c, selfName.isEmpty() ? selfId : selfName, getString(R.string.fork_friends_share), null, v -> {
                Intent send = new Intent(Intent.ACTION_SEND);
                send.setType("text/plain");
                send.putExtra(Intent.EXTRA_TEXT, "https://discord.com/users/" + selfId);
                startActivity(Intent.createChooser(send, getString(R.string.fork_friends_share)));
            }, v -> {
                BottomSheet.menu(c, selfName, new int[]{R.drawable.ic_dl_user}, new CharSequence[]{getString(R.string.fork_friends_unlink)},
                        new boolean[]{true}, i -> {
                            LauncherPreferences.DEFAULT_PREF.edit().remove(PREF_SELF_ID).remove(PREF_SELF_NAME).apply();
                            render();
                        });
                return true;
            }));
        } else {
            mList.addView(row(c, getString(R.string.fork_friends_link), getString(R.string.fork_friends_link_text), null,
                    v -> promptLink(), null));
        }

        mList.addView(section(c, getString(R.string.fork_friends_list)));
        List<String[]> friends = loadFriends();
        if (friends.isEmpty()) {
            TextView empty = ForkUi.text(c, getString(R.string.fork_friends_empty), 14, false);
            empty.setTextColor(0xFF9AA1AD);
            empty.setPadding(ForkUi.dp(c, 4), ForkUi.dp(c, 6), 0, ForkUi.dp(c, 6));
            mList.addView(empty);
        }
        for (String[] f : friends) {
            final String name = f[0], id = f[1];
            mList.addView(row(c, name, getString(R.string.fork_friends_tap), null, v -> openProfile(id), v -> {
                BottomSheet.menu(c, name, new int[]{R.drawable.ic_dl_user, R.drawable.ic_dl_back},
                        new CharSequence[]{getString(R.string.fork_friends_open), getString(R.string.fork_friends_remove)},
                        new boolean[]{false, true}, i -> {
                            if (i == 0) {
                                openProfile(id);
                            } else {
                                List<String[]> now = loadFriends();
                                for (int k = now.size() - 1; k >= 0; k--) if (now.get(k)[1].equals(id)) now.remove(k);
                                saveFriends(now);
                                render();
                            }
                        });
                return true;
            }));
        }

        mList.addView(section(c, getString(R.string.fork_friends_find)));
        mList.addView(row(c, getString(R.string.fork_discord_title), getString(R.string.fork_friends_find_text), null,
                v -> NavBar.openDiscord(requireContext()), null));
    }

    private LinearLayout form(Context c, String nameHint, String idHint, String help) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(ForkUi.dp(c, 20), ForkUi.dp(c, 8), ForkUi.dp(c, 20), 0);
        TextView h = ForkUi.text(c, help, 13, false);
        h.setTextColor(0xFF9AA1AD);
        box.addView(h);
        EditText name = new EditText(c);
        name.setSingleLine(true);
        name.setHint(nameHint);
        box.addView(name);
        EditText id = new EditText(c);
        id.setSingleLine(true);
        id.setInputType(InputType.TYPE_CLASS_NUMBER);
        id.setHint(idHint);
        box.addView(id);
        return box;
    }

    private void promptLink() {
        Context c = requireContext();
        LinearLayout box = form(c, getString(R.string.fork_friends_name_hint), getString(R.string.fork_friends_id_hint),
                getString(R.string.fork_friends_id_help));
        EditText name = (EditText) box.getChildAt(1), id = (EditText) box.getChildAt(2);
        new AlertDialog.Builder(c)
                .setTitle(R.string.fork_friends_link)
                .setView(box)
                .setPositiveButton(android.R.string.ok, (d, w) -> {
                    String sid = id.getText().toString().trim();
                    if (!validId(sid)) {
                        Toast.makeText(c, R.string.fork_friends_id_bad, Toast.LENGTH_LONG).show();
                        return;
                    }
                    LauncherPreferences.DEFAULT_PREF.edit().putString(PREF_SELF_ID, sid)
                            .putString(PREF_SELF_NAME, name.getText().toString().trim()).apply();
                    render();
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void promptAddFriend() {
        Context c = requireContext();
        LinearLayout box = form(c, getString(R.string.fork_friends_nick_hint), getString(R.string.fork_friends_id_hint),
                getString(R.string.fork_friends_id_help));
        EditText name = (EditText) box.getChildAt(1), id = (EditText) box.getChildAt(2);
        new AlertDialog.Builder(c)
                .setTitle(R.string.fork_friends_add)
                .setView(box)
                .setPositiveButton(R.string.fork_friends_add_go, (d, w) -> {
                    String sid = id.getText().toString().trim();
                    if (!validId(sid)) {
                        Toast.makeText(c, R.string.fork_friends_id_bad, Toast.LENGTH_LONG).show();
                        return;
                    }
                    String nick = name.getText().toString().trim();
                    List<String[]> now = loadFriends();
                    boolean exists = false;
                    for (String[] f : now) if (f[1].equals(sid)) exists = true;
                    if (!exists) {
                        now.add(new String[]{nick.isEmpty() ? sid : nick, sid});
                        saveFriends(now);
                    }
                    render();
                    openProfile(sid);
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private TextView section(Context c, String title) {
        TextView t = ForkUi.text(c, title.toUpperCase(), 12, true);
        t.setTextColor(AccentColor.get());
        t.setPadding(ForkUi.dp(c, 4), ForkUi.dp(c, 14), 0, ForkUi.dp(c, 6));
        return t;
    }

    private View row(Context c, String name, String sub, @Nullable View right, @Nullable View.OnClickListener click,
                     @Nullable View.OnLongClickListener longClick) {
        LinearLayout row = new LinearLayout(c);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(ForkUi.dp(c, 12), ForkUi.dp(c, 10), ForkUi.dp(c, 12), ForkUi.dp(c, 10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ThemeColors.sidebar());
        bg.setCornerRadius(ForkUi.dp(c, 16));
        bg.setStroke(ForkUi.dp(c, 1), 0x14FFFFFF);
        row.setBackground(bg);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = ForkUi.dp(c, 8);
        row.setLayoutParams(rlp);

        TextView avatar = ForkUi.text(c, name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(), 16, true);
        avatar.setGravity(Gravity.CENTER);
        avatar.setTextColor(DivineTheme.onColor(AccentColor.get()));
        GradientDrawable ag = new GradientDrawable();
        ag.setShape(GradientDrawable.OVAL);
        ag.setColor(AccentColor.get());
        avatar.setBackground(ag);
        row.addView(avatar, new LinearLayout.LayoutParams(ForkUi.dp(c, 40), ForkUi.dp(c, 40)));

        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(ForkUi.dp(c, 12), 0, ForkUi.dp(c, 8), 0);
        texts.addView(ForkUi.text(c, name, 15, true));
        TextView s = ForkUi.text(c, sub, 12, false);
        s.setTextColor(0xFF9AA1AD);
        texts.addView(s);
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (right != null) row.addView(right);
        if (click != null) { row.setClickable(true); row.setOnClickListener(click); }
        if (longClick != null) row.setOnLongClickListener(longClick);
        return row;
    }
}
