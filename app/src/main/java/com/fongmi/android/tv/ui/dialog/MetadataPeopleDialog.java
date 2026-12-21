package com.fongmi.android.tv.ui.dialog;

import android.app.Dialog;
import android.content.SharedPreferences;
import android.content.Intent;
import android.net.Uri;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.fragment.app.FragmentActivity;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.LifecycleOwner;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.fongmi.android.tv.R;
import com.fongmi.android.tv.databinding.DialogMetadataPeopleBinding;
import com.fongmi.android.tv.event.ConfigEvent;
import com.fongmi.android.tv.metadata.DetailMetadata.Query;
import com.fongmi.android.tv.metadata.DetailMetadata.Resource;
import com.fongmi.android.tv.metadata.DetailMetadata.Source;
import com.fongmi.android.tv.metadata.MetadataPeople;
import com.fongmi.android.tv.metadata.MetadataPeople.Credit;
import com.fongmi.android.tv.metadata.MetadataPeople.Person;
import com.fongmi.android.tv.metadata.MetadataPeople.Ref;
import com.fongmi.android.tv.metadata.MetadataPeople.Photos;
import com.fongmi.android.tv.metadata.MetadataPeople.Scope;
import com.fongmi.android.tv.metadata.MetadataPeople.Work;
import com.fongmi.android.tv.metadata.MetadataPeople.Works;
import com.fongmi.android.tv.metadata.MetadataPreferences;
import com.fongmi.android.tv.metadata.MetadataRepository;
import com.fongmi.android.tv.ui.adapter.TmdbPhotoAdapter;
import com.fongmi.android.tv.ui.helper.TmdbNavigation;
import com.fongmi.android.tv.utils.ImgUtil;
import com.github.catvod.utils.Prefers;
import com.fongmi.android.tv.utils.Task;
import com.fongmi.android.tv.theme.ThemeController;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.function.Supplier;
import org.greenrobot.eventbus.EventBus;
import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

/** Native source-local people browsing; every provider operation runs on the worker. */
public final class MetadataPeopleDialog implements DefaultLifecycleObserver {
    private final FragmentActivity activity;
    private final MetadataRepository repository;
    private final Resource resource;
    private final Query query;
    private final Supplier<Resource> resourceCurrent;
    private final Executor worker;
    private final Executor ui;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final long policyRevision;
    private final DialogMetadataPeopleBinding binding;
    private final Dialog dialog;
    private final Requests requests = new Requests();
    private final Rows rows = new Rows();
    private final TmdbPhotoAdapter photoRows = new TmdbPhotoAdapter();
    private final SharedPreferences.OnSharedPreferenceChangeListener changed = (prefs, key) -> {
        if (key != null && (key.startsWith("detail_external_metadata") || key.startsWith("detail_metadata_binding_v1_") || key.equals("detail_metadata_fields_v1")
                || key.equals("detail_metadata_wikidata") || key.equals("detail_metadata_imdb"))) dismiss();
    };
    private final ViewTreeObserver.OnGlobalLayoutListener resize = this::configureWindow;
    private List<Source> sources = List.of();
    private Source source;
    private Scope scope;
    private final Set<Scope> acquiredScopes = ConcurrentHashMap.newKeySet();
    private Ref person;
    private String personName;
    private List<Credit> credits;
    private FutureTask<Void> pending;
    private boolean viewingPhoto;
    private Credit initialPerson;
    private Runnable onDismissAction;
    private volatile boolean closed;

    public static MetadataPeopleDialog show(FragmentActivity activity, MetadataRepository repository,
                                            Resource resource, Query query) {
        return show(activity, repository, resource, query, () -> resource, Task::execute,
                null);
    }

    public static MetadataPeopleDialog show(FragmentActivity activity, MetadataRepository repository,
                                            Resource resource, Query query, Supplier<Resource> resourceCurrent,
                                            Executor worker, Executor ui) {
        MetadataPeopleDialog panel = new MetadataPeopleDialog(activity, repository, resource, query,
                resourceCurrent, worker, ui);
        panel.show();
        return panel;
    }

    public static MetadataPeopleDialog showPerson(FragmentActivity activity, MetadataRepository repository,
                                                  Resource resource, Query query, Credit person,
                                                  Supplier<Resource> current, Executor worker, Executor ui) {
        MetadataPeopleDialog panel = new MetadataPeopleDialog(activity, repository, resource, query, current, worker, ui);
        panel.initialPerson = person;
        panel.show();
        return panel;
    }

    private MetadataPeopleDialog(FragmentActivity activity, MetadataRepository repository, Resource resource,
                                 Query query, Supplier<Resource> resourceCurrent, Executor worker, Executor ui) {
        this.activity = activity;
        this.repository = repository;
        this.resource = resource;
        this.query = query;
        this.resourceCurrent = resourceCurrent;
        this.worker = worker;
        this.ui = ui == null ? runnable -> handler.post(runnable) : ui;
        policyRevision = MetadataPreferences.policyRevision();
        binding = DialogMetadataPeopleBinding.inflate(LayoutInflater.from(new ContextThemeWrapper(activity,
                R.style.Theme_WebHTV_Dialog)));
        dialog = new Dialog(binding.getRoot().getContext());
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(binding.getRoot());
        dialog.setOnDismissListener(value -> release());
        dialog.setOnKeyListener((value, key, event) -> {
            if (key != android.view.KeyEvent.KEYCODE_BACK || event.getAction() != android.view.KeyEvent.ACTION_UP) return false;
            back();
            return true;
        });
        binding.peopleList.setLayoutManager(new LinearLayoutManager(activity));
        binding.peopleList.setAdapter(rows);
        binding.peopleBiography.setOnClickListener(view -> section("biography"));
        binding.peopleBiographyArticle.setOnClickListener(view -> openAttributionUrl(true));
        binding.peopleBiographyLicense.setOnClickListener(view -> openAttributionUrl(false));
        binding.peoplePhotos.setOnClickListener(view -> section("photos"));
        binding.peopleWorks.setOnClickListener(view -> section("works"));
        binding.peopleRetry.setOnClickListener(view -> load());
        binding.peopleBack.setOnClickListener(view -> back());
        binding.peopleClose.setOnClickListener(view -> dismiss());
        photoRows.setOnItemClickListener((url, position) -> {
            if (!current() || !"photos".equals(requests.section())) return;
            Photos photos = (Photos) requests.data();
            if (photos == null || position < 0 || position >= photos.items().size()) return;
            viewingPhoto = true;
            binding.peopleList.setVisibility(View.GONE);
            binding.peoplePhotoViewer.setVisibility(View.VISIBLE);
            binding.peoplePhotoViewer.setContentDescription(activity.getString(R.string.metadata_people_photo,
                    position + 1, photos.items().size()));
            ImgUtil.load(personName, photos.items().get(position), binding.peoplePhotoViewer);
        });
    }

    private void show() {
        if (activity.isFinishing() || activity.isDestroyed()) { release(); return; }
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            var shell = LightDialog.shell(dialog.getContext());
            window.setBackgroundDrawable(shell);
            window.getDecorView().setPadding(0, 0, 0, 0);
            ThemeController.bindDialog(dialog);
            ThemeController.bindWindowBackground(shell);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams params = window.getAttributes();
            params.dimAmount = 0.65f;
            window.setAttributes(params);
            window.getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(resize);
        }
        activity.getWindow().getDecorView().getViewTreeObserver().addOnGlobalLayoutListener(resize);
        activity.getLifecycle().addObserver(this);
        Prefers.getPrefers().registerOnSharedPreferenceChangeListener(changed);
        EventBus.getDefault().register(this);
        sources = repository.peopleSources(resource);
        sourceButtons();
        configureWindow();
        if (initialPerson != null && sources.contains(initialPerson.ref().source())) switchSource(initialPerson.ref().source());
        else if (initialPerson == null && !sources.isEmpty()) switchSource(sources.get(0));
        else { requests.select("credits"); render(); }
    }

    private void sourceButtons() {
        for (Source value : List.of(Source.TMDB, Source.DOUBAN, Source.BANGUMI)) {
            TextView button = sourceButton(value);
            button.setVisibility(initialPerson == null && sources.contains(value) ? View.VISIBLE : View.GONE);
            button.setSelected(source == value);
            button.setOnClickListener(view -> switchSource(value));
        }
    }

    private TextView sourceButton(Source value) {
        return switch (value) {
            case TMDB -> binding.peopleSourceTmdb;
            case DOUBAN -> binding.peopleSourceDouban;
            case BANGUMI -> binding.peopleSourceBangumi;
            default -> throw new IllegalArgumentException("Not a people provider");
        };
    }

    private void switchSource(Source value) {
        if (!current() || !sources.contains(value) || (source == value && scope != null)) return;
        cancel();
        for (Scope acquired : acquiredScopes) invalidate(acquired);
        scope = null;
        source = value;
        person = null;
        personName = null;
        credits = null;
        requests.reset("credits");
        sourceButtons();
        hidePhoto();
        load();
    }

    private void openPerson(Credit credit) {
        if (!current() || credit == null || credit.ref() == null || scope == null
                || credit.ref().source() != source || credits == null
                || credits.stream().noneMatch(item -> item.ref().equals(credit.ref()))) return;
        int detailMode = activity.getIntent().getIntExtra("detail_mode", com.fongmi.android.tv.setting.Setting.getDetailOpenMode());
        dismiss();
        com.fongmi.android.tv.ui.activity.TmdbPersonActivity.start(activity, credit.ref(), resource, query, resource.siteKey(), detailMode);
    }

    private void section(String section) {
        if (!current() || person == null || section.equals(requests.section())) return;
        cancel();
        hidePhoto();
        requests.select(section);
        load();
    }

    private void back() {
        if (!current()) return;
        if (viewingPhoto) { hidePhoto(); render(); return; }
        if (person == null || initialPerson != null) { dismiss(); return; }
        cancel();
        person = null;
        personName = null;
        requests.reset("credits");
        if (credits != null) requests.complete(requests.begin(), credits, credits.isEmpty());
        load();
    }

    private boolean current() {
        if (closed || !dialog.isShowing() || activity.isFinishing() || activity.isDestroyed()) return false;
        boolean active;
        try {
            active = Objects.equals(resource, resourceCurrent.get()) && MetadataPreferences.policyRevision() == policyRevision
                    && (scope == null || repository.peopleCurrent(scope));
        } catch (RuntimeException invalid) { active = false; }
        if (!active) dismiss();
        return active;
    }

    private void load() {
        if (!current()) return;
        if (source == null) { render(); return; }
        long token = requests.begin();
        if (token < 0) { render(); return; }
        render();
        Scope existing = scope;
        Ref ref = person;
        Source selected = source;
        String section = requests.section();
        FutureTask<Void> task = new FutureTask<>(() -> {
            Scope resolved = existing;
            Object data = null;
            String failure = null;
            try {
                if (!requests.current(token) || Thread.currentThread().isInterrupted()) return null;
                if (resolved == null) {
                    resolved = repository.resolvePeopleScope(resource, selected, query);
                    if (resolved != null) acquiredScopes.add(resolved);
                }
                if (resolved == null) failure = "no-match";
                else if (!requests.current(token) || Thread.currentThread().isInterrupted()) {
                    if (existing == null) invalidate(resolved);
                    return null;
                } else data = switch (section) {
                    case "credits" -> repository.people(resolved, query.language());
                    case "biography" -> repository.person(resolved, ref, query.language());
                    case "photos" -> repository.personPhotos(resolved, ref, query.language());
                    case "works" -> repository.personWorks(resolved, ref, query.language());
                    default -> null;
                };
                if (resolved != null && data == null) failure = "error";
            } catch (UnsupportedOperationException unsupported) { failure = "unsupported"; }
            catch (Exception error) { failure = "error"; }
            Scope resultScope = resolved;
            Object result = data;
            String resultFailure = failure;
            if (!requests.current(token)) {
                if (existing == null && resultScope != null) invalidate(resultScope);
                return null;
            }
            ui.execute(() -> {
                if (!requests.current(token) || !current()) {
                    if (existing == null && resultScope != null) invalidate(resultScope);
                    return;
                }
                if (resultScope != null && !repository.peopleCurrent(resultScope)) {
                    invalidate(resultScope);
                    dismiss();
                    return;
                }
                scope = resultScope;
                if (resultFailure != null) requests.fail(token, resultFailure);
                else {
                    requests.complete(token, result, initialPerson != null && section.equals("credits") || empty(result));
                    if (section.equals("credits") && result instanceof List<?>) {
                        credits = (List<Credit>) result;
                        if (initialPerson != null) {
                            for (Credit credit : credits) if (credit.ref().equals(initialPerson.ref())) {
                                openPerson(credit);
                                return;
                            }
                        }
                    }
                }
                render();
            });
            return null;
        });
        pending = task;
        try { worker.execute(task); }
        catch (RuntimeException rejected) { requests.fail(token, "error"); render(); }
    }

    private static boolean empty(Object value) {
        if (value instanceof List<?> data) return data.isEmpty();
        if (value instanceof Person data) return data.biography().isEmpty();
        if (value instanceof Photos data) return data.items().isEmpty();
        if (value instanceof Works data) return data.items().isEmpty();
        return true;
    }

    private void render() {
        binding.peopleBiographyAttribution.setVisibility(View.GONE);
        binding.peopleBiographySource.setText("");
        binding.peopleBiographyModified.setText("");
        if (closed) return;
        String section = requests.section();
        String status = requests.status();
        Object data = requests.data();
        boolean detail = person != null;
        boolean biography = detail && "biography".equals(section);
        boolean photos = detail && "photos".equals(section);
        boolean loaded = "ready".equals(status) || "empty".equals(status);
        binding.peopleTitle.setText(detail ? personName : initialPerson != null ? initialPerson.name() : activity.getString(R.string.metadata_people));
        binding.peopleTabs.setVisibility(detail ? View.VISIBLE : View.GONE);
        binding.peopleBiography.setSelected(biography);
        binding.peoplePhotos.setSelected(photos);
        binding.peopleWorks.setSelected(detail && "works".equals(section));
        binding.peopleBiographyScroll.setVisibility(biography && loaded ? View.VISIBLE : View.GONE);
        binding.peopleList.setVisibility((initialPerson == null || detail) && !biography && loaded && !viewingPhoto ? View.VISIBLE : View.GONE);
        binding.peopleRetry.setVisibility(!loaded && !"loading".equals(status) && source != null ? View.VISIBLE : View.GONE);
        binding.peopleClose.setVisibility(View.VISIBLE);
        binding.peopleBack.setVisibility(View.VISIBLE);
        int label = source == null ? R.string.metadata_people_disabled : switch (status) {
            case "loading", "idle" -> R.string.metadata_people_loading;
            case "no-match" -> R.string.metadata_people_no_match;
            case "error" -> R.string.metadata_people_error;
            case "unsupported" -> R.string.metadata_people_unsupported;
            case "empty" -> biography ? R.string.metadata_people_biography_missing : photos
                    ? R.string.metadata_people_photos_empty : detail ? R.string.metadata_people_works_empty : R.string.metadata_people_empty;
            default -> 0;
        };
        binding.peopleStatus.setText(label == 0 ? "" : activity.getString(label));
        if (loaded && source != null && !"empty".equals(status)) binding.peopleStatus.setText(sourceButton(source).getText());
        boolean preview = data instanceof Photos photoData && !photoData.complete()
                || data instanceof Works workData && !workData.complete();
        binding.peoplePreview.setVisibility(preview ? View.VISIBLE : View.GONE);
        if (biography && data instanceof Person value) {
            binding.peopleBiographyText.setText(biography(value));
            MetadataPeople.BiographyAttribution attribution = attribution(requests);
            boolean attributed = attribution != null && !attribution.url().isEmpty();
            binding.peopleBiographyAttribution.setVisibility(attributed ? View.VISIBLE : View.GONE);
            binding.peopleBiographySource.setText(attributed ? activity.getString(R.string.metadata_biography_source, attribution.language()) : "");
            binding.peopleBiographyModified.setText(attributed ? activity.getString(attribution.modified() ? R.string.metadata_biography_modified : R.string.metadata_biography_unmodified) : "");
        } else if (photos && data instanceof Photos value) {
            binding.peopleList.setLayoutManager(new LinearLayoutManager(activity, RecyclerView.HORIZONTAL, false));
            binding.peopleList.setAdapter(photoRows);
            photoRows.setItems(value.items());
        } else {
            binding.peopleList.setLayoutManager(new LinearLayoutManager(activity));
            binding.peopleList.setAdapter(rows);
            rows.items.clear();
            if (data instanceof List<?> value) rows.items.addAll(value);
            if (data instanceof Works value) rows.items.addAll(value.items());
            rows.notifyDataSetChanged();
        }
    }

    static MetadataPeople.BiographyAttribution attribution(Requests requests) {
        if (!"biography".equals(requests.section()) || !"ready".equals(requests.status())) return null;
        return requests.data() instanceof Person value ? value.biographyAttribution() : null;
    }

    private void openAttributionUrl(boolean article) {
        if (!current()) return;
        MetadataPeople.BiographyAttribution value = attribution(requests);
        if (value == null) return;
        try {
            // The model admits only language.wikipedia.org articles and the fixed CC BY-SA URL.
            Uri uri = Uri.parse(article ? value.url() : value.licenseUrl());
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            if (intent.resolveActivity(activity.getPackageManager()) != null && current()) activity.startActivity(intent);
        } catch (RuntimeException ignored) { }
    }

    private String biography(Person value) {
        StringBuilder text = new StringBuilder(value.biography().isEmpty()
                ? activity.getString(R.string.metadata_people_biography_missing) : value.biography());
        for (MetadataPeople.Attribute attribute : value.attributes()) {
            if (!attribute.value().isEmpty()) text.append("\n\n").append(attribute.label()).append(": ").append(attribute.value());
        }
        return text.toString();
    }

    private void hidePhoto() {
        viewingPhoto = false;
        ImgUtil.clear(binding.peoplePhotoViewer);
        binding.peoplePhotoViewer.setVisibility(View.GONE);
    }

    private void invalidate(Scope value) {
        repository.invalidatePeople(value);
        acquiredScopes.remove(value);
    }

    private void cancel() {
        if (pending != null) pending.cancel(true);
        pending = null;
    }

    public void setOnDismissAction(Runnable action) {
        if (closed) { if (action != null) action.run(); }
        else onDismissAction = action;
    }

    public boolean isShowing() { return !closed && dialog.isShowing(); }
    public void dismiss() {
        release();
        if (dialog.isShowing()) dialog.dismiss();
    }

    private void release() {
        if (closed) return;
        closed = true;
        requests.close();
        cancel();
        for (Scope acquired : acquiredScopes) invalidate(acquired);
        scope = null;
        hidePhoto();
        Prefers.getPrefers().unregisterOnSharedPreferenceChangeListener(changed);
        EventBus.getDefault().unregister(this);
        activity.getLifecycle().removeObserver(this);
        handler.removeCallbacksAndMessages(null);
        Runnable action = onDismissAction;
        onDismissAction = null;
        if (action != null) action.run();
        activity.getWindow().getDecorView().getViewTreeObserver().removeOnGlobalLayoutListener(resize);
        if (dialog.getWindow() != null) dialog.getWindow().getDecorView().getViewTreeObserver().removeOnGlobalLayoutListener(resize);
    }

    @Override public void onStop(LifecycleOwner owner) { dismiss(); }
    @Override public void onDestroy(LifecycleOwner owner) { dismiss(); }
    @Subscribe(threadMode = ThreadMode.MAIN) public void onConfig(ConfigEvent event) {
        if (event.isVod()) dismiss();
    }

    private void configureWindow() {
        if (!dialog.isShowing() || dialog.getWindow() == null) return;
        Rect visible = new Rect();
        activity.getWindow().getDecorView().getWindowVisibleDisplayFrame(visible);
        var metrics = activity.getResources().getDisplayMetrics();
        int width = Math.max(1, Math.min((visible.width() > 0 ? visible.width() : metrics.widthPixels) - dp(32), dp(840)));
        int height = Math.max(1, Math.min((visible.height() > 0 ? visible.height() : metrics.heightPixels) - dp(32), dp(560)));
        var attributes = dialog.getWindow().getAttributes();
        if (attributes.width != width || attributes.height != height) dialog.getWindow().setLayout(width, height);
    }
    private int dp(int value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }

    private final class Rows extends RecyclerView.Adapter<Rows.Holder> {
        final List<Object> items = new ArrayList<>();
        @Override public int getItemViewType(int position) { return items.get(position) instanceof Work ? 1 : 0; }
        @Override public Holder onCreateViewHolder(ViewGroup parent, int type) {
            return new Holder(LayoutInflater.from(parent.getContext()).inflate(type == 1
                    ? R.layout.adapter_metadata_person_work : R.layout.adapter_metadata_person, parent, false), type);
        }
        @Override public void onBindViewHolder(Holder holder, int position) {
            Object item = items.get(position);
            if (item instanceof Credit value) {
                holder.title.setText(value.name());
                holder.role.setText(value.role());
                ImgUtil.load(value.name(), value.portrait(), holder.image);
                holder.itemView.setContentDescription(value.name() + " · " + value.role());
                holder.itemView.setOnClickListener(view -> openPerson(value));
            } else if (item instanceof Work value) {
                String search = activity.getString(R.string.metadata_people_search_work, value.title());
                holder.title.setText(search);
                holder.role.setText((value.year() == 0 ? "" : value.year() + " · ") + value.role());
                ImgUtil.load(value.title(), value.poster(), holder.image);
                holder.itemView.setContentDescription(search);
                holder.itemView.setOnClickListener(view -> {
                    if (!current() || scope == null) return;
                    Scope captured = scope;
                    long context = requests.context();
                    TmdbNavigation.openMetadataWork(activity, resource.siteKey(), value,
                            () -> !closed && requests.context() == context && repository.peopleCurrent(captured)
                                    && MetadataPreferences.policyRevision() == policyRevision && Objects.equals(resource, resourceCurrent.get()));
                });
            }
        }
        @Override public void onViewRecycled(Holder holder) { ImgUtil.clear(holder.image); }
        @Override public int getItemCount() { return items.size(); }
        final class Holder extends RecyclerView.ViewHolder {
            final TextView title;
            final TextView role;
            final ImageView image;
            Holder(View view, int type) {
                super(view);
                title = view.findViewById(type == 1 ? R.id.peopleWorkTitle : R.id.peopleName);
                role = view.findViewById(type == 1 ? R.id.peopleWorkRole : R.id.peopleRole);
                image = view.findViewById(type == 1 ? R.id.peopleWorkPoster : R.id.peoplePortrait);
            }
        }
    }

    static final class Requests {
        private static final class Tab {
            String status = "idle";
            Object data;
        }
        private final Map<String, Tab> tabs = new HashMap<>();
        private String section = "credits";
        private long token;
        private long context;
        private boolean closed;
        synchronized void select(String value) {
            if (!section.equals(value)) {
                Tab old = tabs.get(section);
                if (old != null && "loading".equals(old.status)) old.status = "idle";
                section = value;
                token++;
                context++;
            }
        }
        synchronized void reset(String value) {
            token++;
            context++;
            tabs.clear();
            section = value;
        }
        synchronized long begin() {
            Tab tab = tab();
            if (closed || "loading".equals(tab.status) || "ready".equals(tab.status) || "empty".equals(tab.status)) return -1;
            tab.status = "loading";
            return ++token;
        }
        synchronized boolean current(long expected) { return !closed && expected == token; }
        synchronized boolean complete(long expected, Object data, boolean empty) {
            if (!current(expected)) return false;
            tab().data = data;
            tab().status = empty ? "empty" : "ready";
            return true;
        }
        synchronized boolean fail(long expected, String status) {
            if (!current(expected)) return false;
            tab().status = status;
            return true;
        }
        synchronized String status() { return tab().status; }
        synchronized Object data() { return tab().data; }
        synchronized String section() { return section; }
        synchronized long context() { return context; }
        synchronized void close() { closed = true; token++; context++; tabs.clear(); }
        private Tab tab() { return tabs.computeIfAbsent(section, key -> new Tab()); }
    }
}
