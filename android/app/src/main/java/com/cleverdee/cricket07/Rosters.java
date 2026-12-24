package com.cleverdee.cricket07;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/* Rosters: the .ros files the game itself saves and loads (My Cricket, Load/Save), which players also share.

   The game keeps each in My Documents as "EA SPORTS(TM) Cricket 07/<name>.ros/<name>.ros", and at startup loads the
   one written last. Rosters added here go in the same place, so the game's own menus see them too, and nothing is moved
   or replaced: start.txt says which one the game should start with, and the host shows only that one to the startup
   search (RC_ROSTER, host/kernel32.c). Without start.txt (the screen was never used) that is the last one written.

   The game passes over saves whose name is longer than 11 characters with the .ros (FUN_005cb3f0), so a roster is
   stored under a short name; names.txt has the full one, for the screens here.

   The file (all little-endian): a 28-byte header, 7 x u32: "MC02", the file's size, the sizes of two parts (0 and
   PAYLOAD here), their checksums, and the checksum of the header's first 24 bytes; then the payload, which the game
   copies over its database: 67 teams x 2808 bytes (first 20 x u16 player ids), 1200 players x 360 (u16 id, u16
   commentary name, 16-byte name, ...), 67 team names x 60, 80 created players' names x 48. */
final class Rosters {
    static final int TEAMS = 67, TEAM = 2808, PLAYERS = 1200, PLAYER = 360, SQUAD = 20;
    static final int HEAD = 28, AT_PLAYERS = HEAD + TEAMS * TEAM, AT_NAMES = AT_PLAYERS + PLAYERS * PLAYER;
    static final int PAYLOAD = TEAMS * TEAM + PLAYERS * PLAYER + TEAMS * 60 + 80 * 48, SIZE = HEAD + PAYLOAD;
    private static final int MAGIC = 0x4d433032, MAX_NAME = 7, MAX_TITLE = 24;
    private static final String FOLDER = "Documents and Settings/Player/My Documents/EA SPORTS(TM) Cricket 07";

    private Rosters() {}

    static File dir(File user) { return new File(user, FOLDER); }
    private static File dir(Context c) { return dir(new File(c.getExternalFilesDir(null), "userdata")); }
    private static File start(Context c) { return new File(c.getExternalFilesDir(null), "rosters/start.txt"); }
    private static File titles(Context c) { return new File(c.getExternalFilesDir(null), "rosters/names.txt"); }
    static File file(Context c, String name) { return new File(dir(c), name + ".ros/" + name + ".ros"); }

    /* ------------------------------------------------------------------ which ones there are, and which is used */

    /* the names, sorted */
    static List<String> list(Context c) {
        List<String> out = new ArrayList<>();
        File[] kids = dir(c).listFiles();
        if (kids != null) for (File k : kids) {
            String n = k.getName();
            if (n.length() <= MAX_NAME + 4 && n.toLowerCase(Locale.US).endsWith(".ros") && new File(k, n).isFile()) out.add(n.substring(0, n.length() - 4));
        }
        Collections.sort(out);
        return out;
    }

    /* the name to show: the file's own when it was added, or what the game saved it as */
    static String title(Context c, String name) {
        String t = Mods.readMap(titles(c)).get(name);
        return t == null ? name : t;
    }

    private static void setTitle(Context c, String name, String title) throws IOException {
        java.util.Map<String, String> m = Mods.readMap(titles(c));
        if (title == null || title.equals(name)) m.remove(name);
        else m.put(name, title);
        StringBuilder s = new StringBuilder();
        for (java.util.Map.Entry<String, String> e : m.entrySet()) s.append(e.getKey()).append('|').append(e.getValue()).append('\n');
        Mods.write(titles(c), s.toString());
    }

    /* The roster the game starts with, or null for its own. A roster saved in the game after the last choice here wins:
       that's what the player worked on last. */
    static String current(Context c) {
        List<String> all = list(c);
        String name = chosen(c);
        long newest = start(c).lastModified();   /* 0 if there's none */
        for (String n : all) {
            long t = file(c, n).lastModified();
            if (t > newest) { newest = t; name = n; }
        }
        return all.contains(name) ? name : null;
    }

    private static String chosen(Context c) {
        List<String> l = Mods.readLines(start(c));
        return l.isEmpty() || !l.get(0).startsWith("=") ? null : l.get(0).substring(1);
    }

    /* name: null for the game's own */
    static void choose(Context c, String name) throws IOException {
        Mods.write(start(c), name == null ? "original\n" : "=" + name + "\n");
        long now = start(c).lastModified();   /* a clock set back must not leave older rosters looking newer */
        for (String n : list(c)) now = Math.max(now, file(c, n).lastModified());
        start(c).setLastModified(now);
    }

    /* The roster for this start of the game: "" for its own, else "<name>.ros".
       A damaged file is passed over (the game would stop on an error message). */
    static String forStart(Context c) {
        String name = current(c);
        return name == null || checkFile(file(c, name)) != null ? "" : name + ".ros";
    }

    /* the roster to play multiplayer with, or null for the game's own */
    static File forMultiplayer(Context c) {
        String n = forStart(c);
        return n.isEmpty() ? null : file(c, n.substring(0, n.length() - 4));
    }

    /* ------------------------------------------------------------------ adding and removing */

    /* Checks a roster and stores it under a free short name made from the wanted one; returns the short name. */
    static String add(Context c, byte[] b, String wanted, List<String> notes) throws IOException, IllegalArgumentException {
        String why = check(b);
        if (why == null) why = prepare(b, notes);
        if (why != null) throw new IllegalArgumentException(wanted + " " + why);
        String title = wanted.replaceAll("(?i)\\.ros$", "").replaceAll("[^A-Za-z0-9 _()-]", " ").replaceAll(" +", " ").trim();
        if (title.length() > MAX_TITLE) title = title.substring(0, MAX_TITLE).trim();
        if (title.isEmpty()) title = "Roster";
        String base = title.length() <= MAX_NAME ? title : title.replaceAll("[^A-Za-z0-9]", "");
        if (base.isEmpty()) base = "Roster";
        base = base.substring(0, Math.min(base.length(), MAX_NAME));
        Set<String> taken = new HashSet<>();
        File[] kids = dir(c).listFiles();
        if (kids != null) for (File k : kids) taken.add(k.getName().toLowerCase(Locale.US));
        String name = base;
        for (int i = 2; taken.contains(name.toLowerCase(Locale.US) + ".ros"); i++) {
            String tail = String.valueOf(i);
            name = base.substring(0, Math.min(base.length(), MAX_NAME - tail.length())) + tail;
        }
        Set<String> shown = new HashSet<>();
        for (String n : list(c)) shown.add(title(c, n).toLowerCase(Locale.US));
        String t = title;
        for (int i = 2; shown.contains(t.toLowerCase(Locale.US)); i++) t = title + " (" + i + ")";
        store(file(c, name), b);
        setTitle(c, name, t);
        return name;
    }

    /* written beside its final place and renamed in, so a roster is there whole or not at all */
    private static void store(File f, byte[] b) throws IOException {
        File folder = f.getParentFile(), part = new File(folder.getPath() + ".part");
        SetupActivity.deleteTree(part);
        if (!part.mkdirs()) throw new IOException("can't make a folder for it");
        try (FileOutputStream o = new FileOutputStream(new File(part, f.getName()))) { o.write(b); o.getFD().sync(); }
        catch (IOException e) { SetupActivity.deleteTree(part); throw e; }
        if (!part.renameTo(folder)) { SetupActivity.deleteTree(part); throw new IOException("can't store " + f.getName()); }
    }

    static void remove(Context c, String name) throws IOException {
        if (name.equals(current(c))) choose(c, null);
        SetupActivity.deleteTree(file(c, name).getParentFile());
        setTitle(c, name, null);
    }

    /* Puts a roster in a multiplayer game's fresh saves. Always under the same name, so both phones' games see the
       same thing whatever each player called it. */
    static void copyTo(File roster, File user) throws IOException {
        byte[] b = read(roster);
        if (check(b) != null) throw new IOException("the roster " + check(b));
        store(new File(dir(user), "Roster.ros/Roster.ros"), b);
    }

    /* ------------------------------------------------------------------ checking */

    static String checkFile(File f) {
        try { return check(read(f)); } catch (IOException e) { return "can't be read."; }
    }

    static byte[] read(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) { return read(in); }
    }

    /* the stream's bytes; anything longer than a roster is cut just past its size, which check() then refuses */
    static byte[] read(InputStream in) throws IOException {
        byte[] b = new byte[SIZE + 1];
        int n = 0;
        for (int k; n < b.length && (k = in.read(b, n, b.length - n)) > 0; ) n += k;
        return java.util.Arrays.copyOf(b, n);
    }

    /* The game's own tests: size, "MC02" and the header's checksum. It works out the data's checksum too but then
       ignores a wrong one (FUN_006e077d), and players' roster editors don't update it, so that alone is no reason to
       refuse a file: see prepare. Returns why not, to follow the file's name, or null. */
    static String check(byte[] b) {
        if (b.length < HEAD || le32(b, 0) != MAGIC) return "isn't a Cricket 07 roster.";
        if (b.length < SIZE && le32(b, 4) == SIZE) return "is cut off (an incomplete download?).";
        if (b.length != SIZE || le32(b, 4) != SIZE || le32(b, 8) != 0 || le32(b, 12) != PAYLOAD)
            return "isn't a Cricket 07 roster (it's another kind of save, or from another game).";
        if (le32(b, 24) != crc(b, 0, 24)) return "is damaged: its header is wrong.";
        return null;
    }

    /* For a roster that passed check(): mends what can be mended and adds to notes what the player should know. Returns
       why it can't be used, or null.
       - Names have room for 15 letters; a longer one runs on into the player's stats, so it's cut to 15.
       - A squad naming a player who isn't in the roster, or with too few to field, can crash the game when that team
         is picked. The other teams are fine, so that's a warning, unless the data's checksum is wrong too: then the
         file is damaged rather than edited. (The same player twice in a squad is fine.) */
    static String prepare(byte[] b, List<String> notes) {
        boolean sum = le32(b, 20) == crc(b, HEAD, PAYLOAD);
        Set<Integer> ids = new HashSet<>();
        List<Integer> cut = new ArrayList<>();
        for (int k = 0; k < PLAYERS; k++) {
            int o = AT_PLAYERS + k * PLAYER, id = le16(b, o), e = 4;
            if (id == 0) continue;
            ids.add(id);
            while (e < 20 && b[o + e] != 0) e++;
            if (e == 20) cut.add(o + 19);
        }
        List<String> broken = new ArrayList<>();
        for (int t = 0; t < TEAMS; t++) {
            int n = 0;
            boolean missing = false;
            for (int i = 0; i < SQUAD; i++) {
                int id = le16(b, HEAD + t * TEAM + i * 2);
                if (id == 0) continue;
                n++;
                missing |= !ids.contains(id);
            }
            if (missing || t < TEAMS - 4 && n < 11) broken.add(teamName(b, t));   /* the last 4 are the player's own */
        }
        if (!broken.isEmpty() && !sum) return "is damaged: its squads don't make sense and its checksum is wrong.";
        if (broken.size() > TEAMS / 2) return "is broken: most of its squads have missing players.";
        if (!broken.isEmpty())
            notes.add("Missing players in " + String.join(", ", broken.subList(0, Math.min(4, broken.size())))
                      + (broken.size() > 4 ? " and " + (broken.size() - 4) + " more" : "") + ": the game may close if you pick "
                      + (broken.size() == 1 ? "that team." : "those teams."));
        if (!sum) notes.add("Its checksum doesn't match. That's normal for an edited roster, but if players look wrong in the "
                            + "game, download it again.");
        for (int o : cut) b[o] = 0;
        if (!sum || !cut.isEmpty()) {
            le32(b, 20, crc(b, HEAD, PAYLOAD));
            le32(b, 24, crc(b, 0, 24));
        }
        if (!cut.isEmpty())
            notes.add(cut.size() == 1 ? "One player's name was too long for the game and was shortened."
                                      : cut.size() + " players' names were too long for the game and were shortened.");
        return null;
    }

    static String teamName(byte[] b, int t) {
        String s = text(b, AT_NAMES + t * 60, 32);
        return s.isEmpty() ? "team " + (t + 1) : s;
    }

    /* a team's first few players, for the roster's page */
    static String squad(byte[] b, int t, int max) {
        StringBuilder s = new StringBuilder();
        for (int i = 0, n = 0; i < SQUAD && n < max; i++) {
            int id = le16(b, HEAD + t * TEAM + i * 2);
            for (int k = 0; id != 0 && k < PLAYERS; k++) {
                int o = AT_PLAYERS + k * PLAYER;
                if (le16(b, o) != id) continue;
                s.append(n++ == 0 ? "" : ", ").append(text(b, o + 4, 16));
                break;
            }
        }
        return s.toString();
    }

    private static String text(byte[] b, int o, int max) {
        int e = 0;
        while (e < max && b[o + e] != 0) e++;
        return new String(b, o, e, java.nio.charset.StandardCharsets.ISO_8859_1);
    }

    /* the checksum EA's save library uses (FUN_006e279c): CRC-32, high bit first, seeded with the first 4 bytes */
    private static final int[] T = new int[256];
    static {
        for (int i = 0; i < 256; i++) {
            int v = i << 24;
            for (int k = 0; k < 8; k++) v = v < 0 ? v << 1 ^ 0x04C11DB7 : v << 1;
            T[i] = v;
        }
    }

    static int crc(byte[] b, int off, int len) {
        if (len < 4) return 0;
        int c = ~((b[off] & 255) << 24 | (b[off + 1] & 255) << 16 | (b[off + 2] & 255) << 8 | b[off + 3] & 255);
        for (int i = off + 4; i < off + len; i++) c = (c << 8 | b[i] & 255) ^ T[c >>> 24];
        return ~c;
    }

    private static int le16(byte[] b, int o) { return b[o] & 255 | (b[o + 1] & 255) << 8; }
    private static void le32(byte[] b, int o, int v) { for (int i = 0; i < 4; i++) b[o + i] = (byte) (v >>> 8 * i); }
    private static int le32(byte[] b, int o) { return le16(b, o) | le16(b, o + 2) << 16; }
}
