package com.cleverdee.cricket07;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.Gravity;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/* The Rosters screen: add a roster (.ros, or a .zip with some in it), pick the one the game starts with, go back to
   the game's own, delete one. See Rosters. */
public class RostersActivity extends Activity {
    private static final int PICK = 1;
    private android.widget.LinearLayout mCol;
    private boolean mBusy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        showList();
    }

    @Override
    public void onBackPressed() {
        if (!mBusy) done();
    }

    private void done() {
        startActivity(new Intent(this, MenuActivity.class));
        finish();
    }

    private void showList() {
        mBusy = false;
        mCol = Ui.page(this);
        Ui.title(mCol, "Rosters");
        List<String> all = Rosters.list(this);
        String now = Rosters.current(this);
        Ui.text(mCol, all.isEmpty()
            ? "A roster changes the squads, players and their stats. Add a Cricket 07 roster file (.ros), or a .zip with one in it. "
              + "Rosters you save in the game show up here too."
            : "Tap the roster the game should start with. The others stay in the game's own Load Roster menu.", 14, Ui.SOFT);
        Ui.button(mCol, "Original roster", v -> choose(null)).setNote(now == null ? "IN USE" : "");
        for (String n : all) Ui.button(mCol, Rosters.title(this, n), v -> showRoster(n)).setNote(n.equals(now) ? "IN USE" : "");
        Ui.button(mCol, "Add a roster", v -> pick());
        Ui.button(mCol, "Done", true, v -> done());
        Ui.text(mCol, "Both phones need the same roster to play multiplayer.", 12, Ui.DIM);
    }

    private void choose(String name) {
        try { Rosters.choose(this, name); } catch (IOException e) { message("Couldn't do that", e.getMessage()); return; }
        showList();
    }

    private void showRoster(String name) {
        mCol = Ui.page(this);
        Ui.heading(mCol, Rosters.title(this, name));
        String why;
        byte[] b = null;
        try { b = Rosters.read(Rosters.file(this, name)); why = Rosters.check(b); }
        catch (IOException e) { why = "can't be read."; }
        if (why != null) Ui.text(mCol, "This file " + why + " The game can't use it.", 14, Ui.SOFT);
        else {
            for (int t : new int[] { 0, 7, 13, 27 })   /* Australia, England, India, Pakistan in the game's own */
                Ui.text(mCol, Rosters.teamName(b, t) + ": " + Rosters.squad(b, t, 5) + "...", 12, Ui.DIM);
            if (!name.equals(Rosters.current(this))) Ui.button(mCol, "Use this roster", v -> choose(name));
        }
        Ui.button(mCol, "Delete", true, v -> confirmDelete(name));
        Ui.button(mCol, "Back", true, v -> showList());
    }

    private void confirmDelete(String name) {
        mCol = Ui.page(this);
        Ui.heading(mCol, "Delete " + Rosters.title(this, name) + "?");
        Ui.text(mCol, "The roster file is deleted from the app. This can't be undone. Your other saves stay.", 14, Ui.SOFT);
        Ui.button(mCol, "Delete", v -> {
            try { Rosters.remove(this, name); } catch (IOException e) { message("Couldn't do that", e.getMessage()); return; }
            showList();
        });
        Ui.button(mCol, "Cancel", true, v -> showList());
    }

    /* ------------------------------------------------------------------ adding */

    private void pick() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try { startActivityForResult(i, PICK); }
        catch (android.content.ActivityNotFoundException e) { message("Couldn't do that", "This phone has no file picker."); }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        mBusy = true;
        mCol = Ui.page(this);
        Ui.title(mCol, "Rosters");
        Ui.text(mCol, "Adding the roster...", 16, Ui.SOFT);
        new Thread(() -> {
            String title = "Roster added", msg;
            try { msg = addFrom(uri); }
            catch (IllegalArgumentException e) { title = "Couldn't add it"; msg = e.getMessage(); }
            catch (Exception e) { title = "Couldn't add it"; msg = "That didn't work: " + e.getMessage(); }
            final String t = title, m = msg;
            runOnUiThread(() -> { mBusy = false; message(t, m); });
        }, "rosters").start();
    }

    private String addFrom(Uri uri) throws Exception {
        String name = "Roster";
        try (Cursor c = getContentResolver().query(uri, new String[] { OpenableColumns.DISPLAY_NAME }, null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) name = c.getString(0);
        }
        String lower = name.toLowerCase(Locale.US);
        if (lower.endsWith(".rar") || lower.endsWith(".7z"))
            throw new IllegalArgumentException("That's a " + lower.substring(lower.lastIndexOf('.')) + " file: unpack it first, then add the .ros file in it.");
        if (lower.endsWith(".gob") || lower.endsWith(".big"))
            throw new IllegalArgumentException(name + " is a game file, not a roster: add it on the Mods screen.");
        List<String> added = new ArrayList<>(), refused = new ArrayList<>(), notes = new ArrayList<>();
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("can't open " + name);
            if (lower.endsWith(".zip")) {
                try (ZipInputStream z = new ZipInputStream(in)) {
                    for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                        String p = e.getName().replace('\\', '/'), n = p.substring(p.lastIndexOf('/') + 1);
                        if (e.isDirectory() || n.startsWith("._") || !n.toLowerCase(Locale.US).endsWith(".ros")) continue;
                        try { added.add(Rosters.add(this, Rosters.read(z), n, notes)); }
                        catch (IllegalArgumentException x) { refused.add(x.getMessage()); }
                    }
                }
                if (added.isEmpty() && refused.isEmpty())
                    throw new IllegalArgumentException("There's no roster file (.ros) in " + name + ". If it has game files such as "
                                                       + "data.gob, add it on the Mods screen.");
            } else added.add(Rosters.add(this, Rosters.read(in), name, notes));
        }
        StringBuilder no = new StringBuilder();
        for (String r : refused) no.append('\n').append(r);
        if (added.isEmpty()) throw new IllegalArgumentException(no.toString().trim());
        Rosters.choose(this, added.get(0));
        String first = Rosters.title(this, added.get(0));
        StringBuilder s = new StringBuilder("The game now starts with " + first + ".");
        if (!first.equals(added.get(0)))
            s.append(" Names in the game are short: its own menus call it ").append(added.get(0)).append('.');
        if (added.size() > 1) {
            s.append(" Also added: ");
            for (int i = 1; i < added.size(); i++) s.append(i > 1 ? ", " : "").append(Rosters.title(this, added.get(i)));
            s.append('.');
        }
        for (String n : notes) s.append('\n').append(n);
        if (no.length() > 0) s.append("\nLeft out:").append(no);
        if (Mods.anyApplied(this)) s.append("\nMods are on too: where a mod changes the squads, this roster's are used.");
        return s.toString();
    }

    private void message(String title, String msg) {
        mCol = Ui.page(this);
        Ui.heading(mCol, title);
        Ui.text(mCol, msg, 14, Ui.SOFT).setGravity(Gravity.START);
        Ui.button(mCol, "OK", v -> showList());
    }
}
