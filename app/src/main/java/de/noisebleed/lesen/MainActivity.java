package de.noisebleed.lesen;

import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.util.Log;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.snackbar.Snackbar;

import org.json.JSONException;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import de.noisebleed.lesen.stats.History;
import de.noisebleed.lesen.stats.HistoryStore;
import de.noisebleed.lesen.stats.RoundRecord;
import de.noisebleed.lesen.update.AppUpdater;
import de.noisebleed.lesen.words.OwnLists;
import de.noisebleed.lesen.words.Pile;
import de.noisebleed.lesen.words.WordList;
import de.noisebleed.lesen.words.WordLists;
import de.noisebleed.lesen.words.WordStats;

/** Startbildschirm: die beiden Stapel, der Rekord und der große Start-Knopf. */
public class MainActivity extends AppCompatActivity {

    private static final String TAG = "MainActivity";
    private static final String INSTAGRAM_URL = "https://www.instagram.com/die.lernheldin/";

    private View root;

    /** Pro Start nur einmal von selbst auf ein Update hinweisen, nicht bei jedem onResume. */
    private boolean updateOffered;
    /** Nach der Freigabe "Apps aus dieser Quelle" die Installation erneut anstoßen. */
    private boolean installAfterPermission;

    private final ActivityResultLauncher<String> exportLauncher = registerForActivityResult(
            new ActivityResultContracts.CreateDocument("application/json"), this::exportTo);
    private final ActivityResultLauncher<String[]> importLauncher = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), this::importFrom);
    private final ActivityResultLauncher<String[]> ownListLauncher = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), this::loadOwnListFrom);
    /** Größer ist keine Wortliste; schützt vor versehentlich gewählten Fotos o. Ä. */
    private static final int OWN_MAX_BYTES = 256 * 1024;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        setSupportActionBar(findViewById(R.id.toolbar));
        root = findViewById(R.id.start);

        findViewById(R.id.start).setOnClickListener(v ->
                startActivity(new Intent(this, RoundActivity.class)));
        findViewById(R.id.record_card).setOnClickListener(v ->
                startActivity(new Intent(this, LeaderboardActivity.class)));
        findViewById(R.id.new_words).setOnClickListener(v -> openWords(Pile.NEW));
        findViewById(R.id.word_list).setOnClickListener(v -> chooseList());
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
        WordLists.checkIfDue(this, () -> {
            if (!isFinishing() && !isDestroyed()) {
                refresh();
            }
        });
        if (installAfterPermission) {
            installAfterPermission = !AppUpdater.install(this);
            return;
        }
        if (AppUpdater.readyVersionName(this) != null) {
            offerUpdate();
        } else {
            AppUpdater.checkIfDue(this, (version, error) -> {
                if (version != null) {
                    offerUpdate();
                }
            });
        }
    }

    private void refresh() {
        History history = HistoryStore.load(this);
        WordList list = WordLists.current(this);
        boolean choice = WordLists.hasChoice(this);
        MaterialButton listButton = findViewById(R.id.word_list);
        listButton.setText(choice ? list.title + "  ▾" : list.title);
        listButton.setClickable(choice);
        ((TextView) findViewById(R.id.tagline)).setText(
                getString(R.string.tagline, Format.duration(list.seconds)));
        invalidateOptionsMenu();

        Map<String, WordStats> stats = history.wordStats(list.words);
        int good = 0, practice = 0, fresh = 0;
        for (WordStats s : stats.values()) {
            switch (s.pile()) {
                case GOOD:
                    good++;
                    break;
                case PRACTICE:
                    practice++;
                    break;
                default:
                    fresh++;
            }
        }
        PileView.bind(findViewById(R.id.pile_good), true, good, v -> openWords(Pile.GOOD));
        PileView.bind(findViewById(R.id.pile_practice), false, practice, v -> openWords(Pile.PRACTICE));

        TextView newWords = findViewById(R.id.new_words);
        newWords.setText(fresh > 0
                ? getResources().getQuantityString(R.plurals.new_words, fresh, fresh)
                : getString(R.string.all_words_known, list.words.size()));

        List<RoundRecord> ranked = history.ranked(list.id);
        TextView record = findViewById(R.id.record);
        TextView split = findViewById(R.id.record_split);
        if (ranked.isEmpty()) {
            record.setText(R.string.record_none);
            split.setVisibility(View.GONE);
        } else {
            RoundRecord best = ranked.get(0);
            record.setText(getResources().getQuantityString(R.plurals.record, best.total(), best.total()));
            split.setText(getString(R.string.round_split, best.good(), best.practice()));
            split.setVisibility(View.VISIBLE);
        }
    }

    private void openWords(Pile pile) {
        startActivity(new Intent(this, WordsActivity.class).putExtra(WordsActivity.EXTRA_PILE, pile.name()));
    }

    // ---------------------------------------------------------------- Menü

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        getMenuInflater().inflate(R.menu.menu_main, menu);
        menu.findItem(R.id.dark_theme).setChecked(Settings.isDark(this));
        menu.findItem(R.id.word_list).setVisible(WordLists.hasChoice(this));
        menu.findItem(R.id.own_list_remove).setVisible(WordLists.hasOwn(this));
        return true;
    }

    /** Auswahl der Wortliste: Titel, darunter klein Beschreibung und Anzahl Wörter. */
    private void chooseList() {
        List<WordList> lists = WordLists.all(this);
        if (lists.size() < 2) {
            return;
        }
        WordList current = WordLists.current(this);
        CharSequence[] items = new CharSequence[lists.size()];
        int checked = 0;
        int secondary = ContextCompat.getColor(this, R.color.text_secondary);
        for (int i = 0; i < lists.size(); i++) {
            WordList l = lists.get(i);
            String detail = (l.description.isEmpty() ? "" : l.description + " · ")
                    + (l.pairs.isEmpty()
                        ? getString(R.string.word_list_count, l.words.size())
                        : getString(R.string.word_list_pairs, l.pairs.size()))
                    + (l.seconds == WordList.DEFAULT_SECONDS ? "" : " · " + Format.durationShort(l.seconds));
            SpannableStringBuilder text = new SpannableStringBuilder(l.title).append('\n');
            int start = text.length();
            text.append(detail);
            text.setSpan(new RelativeSizeSpan(0.8f), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            text.setSpan(new ForegroundColorSpan(secondary), start, text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            items[i] = text;
            if (l.id.equals(current.id)) {
                checked = i;
            }
        }
        Dialogs.builder(this)
                .setTitle(R.string.word_list)
                .setSingleChoiceItems(items, checked, (d, which) -> {
                    WordLists.select(this, lists.get(which).id);
                    d.dismiss();
                    refresh();
                })
                .setNeutralButton(R.string.own_list_load_short, (d, w) -> askForOwnList())
                .setNegativeButton(R.string.close, null)
                .show();
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.leaderboard) {
            startActivity(new Intent(this, LeaderboardActivity.class));
            return true;
        }
        if (id == R.id.words) {
            openWords(Pile.PRACTICE);
            return true;
        }
        if (id == R.id.word_list) {
            chooseList();
            return true;
        }
        if (id == R.id.own_list_load) {
            askForOwnList();
            return true;
        }
        if (id == R.id.own_list_remove) {
            chooseOwnListToRemove();
            return true;
        }
        if (id == R.id.dark_theme) {
            Settings.setDark(this, !item.isChecked());
            return true;
        }
        if (id == R.id.export || id == R.id.import_) {
            try {
                if (id == R.id.export) {
                    String date = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new Date());
                    exportLauncher.launch("lesen-fortschritt-" + date + ".json");
                } else {
                    // Manche Dateimanager kennen .json nicht als application/json.
                    importLauncher.launch(new String[]{"application/json", "text/plain", "application/octet-stream"});
                }
            } catch (ActivityNotFoundException e) {
                message(getString(R.string.no_file_picker));
            }
            return true;
        }
        if (id == R.id.check_update) {
            checkForUpdate();
            return true;
        }
        if (id == R.id.about) {
            showAbout();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    // ---------------------------------------------------------------- Export / Import

    private void exportTo(@Nullable Uri uri) {
        if (uri == null) {
            return;
        }
        try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
            if (out == null) {
                throw new IOException("Datei nicht beschreibbar");
            }
            HistoryStore.export(this, out);
            message(getString(R.string.export_done));
        } catch (IOException | SecurityException e) {
            Log.e(TAG, "Export fehlgeschlagen", e);
            message(getString(R.string.export_failed, e.getMessage()));
        }
    }

    private void importFrom(@Nullable Uri uri) {
        if (uri == null) {
            return;
        }
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) {
                throw new IOException("Datei nicht lesbar");
            }
            int added = HistoryStore.importFrom(this, in);
            refresh();
            message(getResources().getQuantityString(R.plurals.import_done, added, added));
        } catch (IOException | JSONException | SecurityException e) {
            Log.e(TAG, "Import fehlgeschlagen", e);
            message(getString(R.string.import_failed, e.getMessage()));
        }
    }

    // ---------------------------------------------------------------- Eigene Wortlisten

    private void askForOwnList() {
        Dialogs.builder(this)
                .setTitle(R.string.own_list_title)
                .setMessage(R.string.own_list_help)
                .setPositiveButton(R.string.own_list_pick, (d, w) -> {
                    try {
                        ownListLauncher.launch(new String[]{"text/*", "application/octet-stream"});
                    } catch (ActivityNotFoundException e) {
                        message(getString(R.string.no_file_picker));
                    }
                })
                .setNegativeButton(R.string.own_list_cancel, null)
                .show();
    }

    private void loadOwnListFrom(@Nullable Uri uri) {
        if (uri == null) {
            return;
        }
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) {
                throw new IOException("Datei nicht lesbar");
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[16 * 1024];
            int n;
            while ((n = in.read(buffer)) != -1) {
                bytes.write(buffer, 0, n);
                if (bytes.size() > OWN_MAX_BYTES) {
                    throw new IllegalArgumentException(getString(R.string.own_list_too_big));
                }
            }
            WordList list = OwnLists.parse(OwnLists.decode(bytes.toByteArray()), displayName(uri));
            boolean replaced = WordLists.putOwn(this, list);
            refresh();
            String count = list.pairs.isEmpty()
                    ? getResources().getQuantityString(R.plurals.own_list_words, list.words.size(), list.words.size())
                    : getResources().getQuantityString(R.plurals.own_list_pairs, list.pairs.size(), list.pairs.size());
            message(getString(replaced ? R.string.own_list_replaced : R.string.own_list_loaded, list.title, count));
        } catch (IllegalArgumentException e) {
            Dialogs.builder(this)
                    .setTitle(R.string.own_list_failed_title)
                    .setMessage(e.getMessage())
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
        } catch (IOException | JSONException | SecurityException e) {
            Log.e(TAG, "Eigene Liste nicht geladen", e);
            Dialogs.builder(this)
                    .setTitle(R.string.own_list_failed_title)
                    .setMessage(String.valueOf(e.getMessage()))
                    .setPositiveButton(android.R.string.ok, null)
                    .show();
        }
    }

    /** Dateiname laut Dateiauswahl, für den Titel; leer, wenn unbekannt. */
    private String displayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME},
                null, null, null)) {
            if (c != null && c.moveToFirst() && !c.isNull(0)) {
                return c.getString(0);
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "Dateiname unbekannt", e);
        }
        String last = uri.getLastPathSegment();
        return last != null ? last : "";
    }

    private void chooseOwnListToRemove() {
        List<WordList> own = WordLists.own(this);
        if (own.isEmpty()) {
            return;
        }
        CharSequence[] titles = new CharSequence[own.size()];
        for (int i = 0; i < own.size(); i++) {
            titles[i] = own.get(i).title;
        }
        Dialogs.builder(this)
                .setTitle(R.string.own_list_remove)
                .setItems(titles, (d, which) -> confirmRemove(own.get(which)))
                .setNegativeButton(R.string.own_list_cancel, null)
                .show();
    }

    private void confirmRemove(WordList list) {
        Dialogs.builder(this)
                .setTitle(getString(R.string.own_list_remove_confirm, list.title))
                .setMessage(R.string.own_list_remove_text)
                .setPositiveButton(R.string.own_list_remove_button, (d, w) -> {
                    try {
                        WordLists.removeOwn(this, list.id);
                        refresh();
                        message(getString(R.string.own_list_removed, list.title));
                    } catch (IOException | JSONException e) {
                        message(String.valueOf(e.getMessage()));
                    }
                })
                .setNegativeButton(R.string.own_list_cancel, null)
                .show();
    }

    private void message(String text) {
        Snackbar.make(root, text, Snackbar.LENGTH_LONG).setAnchorView(root).show();
    }

    // ---------------------------------------------------------------- Update

    private void checkForUpdate() {
        if (!AppUpdater.isAllowed(this)) {
            message(getString(R.string.update_not_allowed));
            return;
        }
        message(getString(R.string.update_checking));
        AppUpdater.check(this, (version, error) -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            if (version != null) {
                updateOffered = false;
                offerUpdate();
            } else {
                message(error != null
                        ? getString(R.string.update_failed, error)
                        : getString(R.string.update_none, BuildConfig.VERSION_NAME));
            }
        });
    }

    private void offerUpdate() {
        String version = AppUpdater.readyVersionName(this);
        if (version == null || updateOffered || isFinishing() || isDestroyed()) {
            return;
        }
        updateOffered = true;
        Dialogs.builder(this)
                .setTitle(R.string.update_available_title)
                .setMessage(getString(R.string.update_available_text, version, BuildConfig.VERSION_NAME))
                .setPositiveButton(R.string.update_install,
                        (d, w) -> installAfterPermission = !AppUpdater.install(this))
                .setNegativeButton(R.string.update_later, null)
                .show();
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            message(getString(R.string.no_browser));
        }
    }

    private void showAbout() {
        View content = getLayoutInflater().inflate(R.layout.dialog_about, null, false);
        content.findViewById(R.id.about_web).setOnClickListener(v -> openUrl(BuildConfig.WEB_URL));
        content.findViewById(R.id.about_instagram).setOnClickListener(v -> openUrl(INSTAGRAM_URL));
        TextView version = content.findViewById(R.id.about_version);
        version.setText(getString(R.string.about_version,
                BuildConfig.VERSION_NAME, BuildConfig.GIT_SHA));
        Dialogs.builder(this)
                .setView(content)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }
}
