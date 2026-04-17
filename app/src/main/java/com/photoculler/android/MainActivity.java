package com.photoculler.android;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.text.TextUtils;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public class MainActivity extends Activity {
    private static final int REQUEST_OPEN_TREE = 1001;
    private static final String PREFS_NAME = "photo_culler_android";
    private static final String KEY_TREE_URI = "tree_uri";
    private static final String KEY_CURRENT_PATH = "current_path";
    private static final String KEY_STATUSES = "statuses_json";

    private static final String STATUS_PENDING = "pending";
    private static final String STATUS_DELETED = "deleted";
    private static final int PREVIEW_CACHE_SIZE = 24;
    private static final int PREVIEW_LOOKAHEAD = 8;
    private static final int PREVIEW_BACKTRACK = 3;
    private static final int DELETED_THUMB_SIZE = 320;
    private static final float SWIPE_TRIGGER_DISTANCE_DP = 72f;
    private static final float SWIPE_MAX_OFF_AXIS_DP = 120f;

    private static final Set<String> RAW_EXTENSIONS = new HashSet<>();
    private static final Set<String> JPG_EXTENSIONS = new HashSet<>();

    static {
        Collections.addAll(
                RAW_EXTENSIONS,
                ".3fr", ".arw", ".cr2", ".cr3", ".dcr", ".dng", ".erf", ".kdc", ".mos", ".mrw",
                ".nef", ".nrw", ".orf", ".pef", ".raf", ".raw", ".rw2", ".sr2", ".srf", ".x3f"
        );
        Collections.addAll(JPG_EXTENSIONS, ".jpg", ".jpeg");
    }

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final java.util.concurrent.ExecutorService scanExecutor = Executors.newSingleThreadExecutor();
    private final ThreadPoolExecutor previewExecutor = new ThreadPoolExecutor(
            2,
            2,
            30L,
            TimeUnit.SECONDS,
            new java.util.concurrent.PriorityBlockingQueue<>()
    );
    private final ArrayList<PhotoEntry> entries = new ArrayList<>();
    private final Map<String, String> persistedStatuses = new HashMap<>();
    private final Set<String> queuedPreviewPaths = new HashSet<>();
    private final java.util.concurrent.ExecutorService thumbnailExecutor = Executors.newFixedThreadPool(2);
    private final LinkedHashMap<String, Bitmap> previewCache = new LinkedHashMap<>(32, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Bitmap> eldest) {
            return size() > PREVIEW_CACHE_SIZE;
        }
    };
    private final LinkedHashMap<String, Bitmap> deletedThumbCache = new LinkedHashMap<>(48, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Bitmap> eldest) {
            return size() > 64;
        }
    };

    private SharedPreferences prefs;
    private Uri currentTreeUri;
    private int currentIndex = -1;
    private boolean isScanning = false;
    private int previewRequestId = 0;
    private int previewTaskId = 0;
    private int previewSessionId = 0;

    private Button pickFolderButton;
    private Button prevButton;
    private Button nextButton;
    private Button deleteButton;
    private Button restoreButton;
    private Button viewDeletedButton;
    private TextView folderText;
    private TextView summaryText;
    private TextView titleText;
    private TextView infoText;
    private TextView previewPlaceholder;
    private ImageView previewImage;
    private ProgressBar previewProgress;
    private View deletedOverlay;
    private View previewTouchSurface;
    private float swipeStartX;
    private float swipeStartY;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
        bindViews();
        bindActions();
        updateSummary();
        updateControls();
        restoreLastSession();
    }

    private void bindViews() {
        pickFolderButton = findViewById(R.id.button_pick_folder);
        prevButton = findViewById(R.id.button_prev);
        nextButton = findViewById(R.id.button_next);
        deleteButton = findViewById(R.id.button_delete);
        restoreButton = findViewById(R.id.button_restore);
        viewDeletedButton = findViewById(R.id.button_view_deleted);
        folderText = findViewById(R.id.text_folder);
        summaryText = findViewById(R.id.text_summary);
        titleText = findViewById(R.id.text_title);
        infoText = findViewById(R.id.text_info);
        previewPlaceholder = findViewById(R.id.text_preview_placeholder);
        previewImage = findViewById(R.id.image_preview);
        previewProgress = findViewById(R.id.progress_preview);
        deletedOverlay = findViewById(R.id.view_deleted_overlay);
        previewTouchSurface = findViewById(R.id.preview_touch_surface);
    }

    private void bindActions() {
        pickFolderButton.setOnClickListener(v -> openFolderPicker());
        prevButton.setOnClickListener(v -> moveSelection(-1));
        nextButton.setOnClickListener(v -> moveSelection(1));
        deleteButton.setOnClickListener(v -> deleteCurrent());
        restoreButton.setOnClickListener(v -> restoreCurrent());
        viewDeletedButton.setOnClickListener(v -> showDeletedItemsDialog());
        previewTouchSurface.setOnTouchListener((view, event) -> handlePreviewSwipe(event));
    }

    private void openFolderPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        intent.addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        intent.addFlags(Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        startActivityForResult(intent, REQUEST_OPEN_TREE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_OPEN_TREE || resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }

        Uri treeUri = data.getData();
        final int flags = data.getFlags()
                & (Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        try {
            getContentResolver().takePersistableUriPermission(
                    treeUri,
                    flags & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            );
        } catch (SecurityException ignored) {
        }

        persistedStatuses.clear();
        loadTree(treeUri, null);
    }

    private void restoreLastSession() {
        String treeUriText = prefs.getString(KEY_TREE_URI, null);
        if (TextUtils.isEmpty(treeUriText)) {
            return;
        }

        Uri treeUri = Uri.parse(treeUriText);
        if (!hasPersistedPermission(treeUri)) {
            folderText.setText("上次目录授权已失效，请重新选择目录。");
            return;
        }

        persistedStatuses.clear();
        persistedStatuses.putAll(loadPersistedStatuses());
        loadTree(treeUri, prefs.getString(KEY_CURRENT_PATH, null));
    }

    private boolean hasPersistedPermission(Uri uri) {
        List<android.content.UriPermission> permissions = getContentResolver().getPersistedUriPermissions();
        for (android.content.UriPermission permission : permissions) {
            if (permission.getUri().equals(uri) && permission.isReadPermission()) {
                return true;
            }
        }
        return false;
    }

    private void loadTree(Uri treeUri, String preferredPath) {
        currentTreeUri = treeUri;
        currentIndex = -1;
        entries.clear();
        clearPreviewPipeline();
        previewImage.setImageBitmap(null);
        previewPlaceholder.setVisibility(View.VISIBLE);
        previewPlaceholder.setText("正在扫描照片，请稍候...");
        previewProgress.setVisibility(View.GONE);
        deletedOverlay.setVisibility(View.GONE);
        titleText.setText(getString(R.string.no_photo_selected));
        infoText.setText(getString(R.string.info_placeholder));
        updateSummary();
        updateControls();

        isScanning = true;
        folderText.setText(describeTree(treeUri));

        scanExecutor.execute(() -> {
            ScanResult result = scanTree(treeUri);
            mainHandler.post(() -> applyScanResult(result, preferredPath));
        });
    }

    private void applyScanResult(ScanResult result, String preferredPath) {
        isScanning = false;
        if (!TextUtils.isEmpty(result.errorMessage)) {
            folderText.setText(result.folderLabel);
            previewPlaceholder.setVisibility(View.VISIBLE);
            previewPlaceholder.setText(result.errorMessage);
            infoText.setText("目录扫描失败。");
            updateSummary();
            updateControls();
            Toast.makeText(this, result.errorMessage, Toast.LENGTH_LONG).show();
            return;
        }

        entries.clear();
        entries.addAll(result.entries);
        folderText.setText(result.folderLabel);
        updateSummary();

        if (entries.isEmpty()) {
            currentIndex = -1;
            titleText.setText("当前目录没有找到 JPG/JPEG 照片。");
            infoText.setText("你可以重新选择目录，或确认目录里是否包含 JPG/JPEG 文件。");
            previewImage.setImageBitmap(null);
            previewPlaceholder.setVisibility(View.VISIBLE);
            previewPlaceholder.setText("没有可处理的照片");
            deletedOverlay.setVisibility(View.GONE);
            updateControls();
            saveState();
            return;
        }

        int restoreIndex = findIndexByRelativePath(preferredPath);
        if (restoreIndex < 0) {
            restoreIndex = findFirstNonDeletedIndex();
        }
        if (restoreIndex < 0) {
            restoreIndex = 0;
        }
        showEntry(restoreIndex);
    }

    private ScanResult scanTree(Uri treeUri) {
        ScanResult result = new ScanResult();
        result.folderLabel = describeTree(treeUri);
        try {
            Uri rootUri = DocumentsContract.buildDocumentUriUsingTree(
                    treeUri,
                    DocumentsContract.getTreeDocumentId(treeUri)
            );
            scanDirectory(treeUri, rootUri, "", result.entries);
        } catch (Exception e) {
            result.errorMessage = "扫描失败: " + e.getMessage();
        }
        return result;
    }

    private void scanDirectory(Uri treeUri, Uri directoryUri, String relativeParent, List<PhotoEntry> sink) {
        List<DocumentNode> directories = new ArrayList<>();
        List<DocumentNode> files = new ArrayList<>();
        ContentResolver resolver = getContentResolver();
        String documentId = DocumentsContract.getDocumentId(directoryUri);
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, documentId);

        try (Cursor cursor = resolver.query(
                childrenUri,
                new String[]{
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE
                },
                null,
                null,
                null
        )) {
            if (cursor == null) {
                return;
            }

            while (cursor.moveToNext()) {
                String childDocumentId = cursor.getString(0);
                String displayName = cursor.getString(1);
                String mimeType = cursor.getString(2);
                Uri childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childDocumentId);
                DocumentNode node = new DocumentNode(childUri, displayName, mimeType);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mimeType)) {
                    directories.add(node);
                } else {
                    files.add(node);
                }
            }
        }

        Comparator<DocumentNode> comparator = (left, right) -> left.name.compareToIgnoreCase(right.name);
        Collections.sort(directories, comparator);
        Collections.sort(files, comparator);

        Map<String, ArrayList<DocumentRef>> rawByStem = new HashMap<>();
        for (DocumentNode file : files) {
            if (!isRaw(file.name)) {
                continue;
            }
            String stem = getStem(file.name).toLowerCase(Locale.ROOT);
            rawByStem.computeIfAbsent(stem, key -> new ArrayList<>())
                    .add(new DocumentRef(file.uri, file.name));
        }

        for (DocumentNode file : files) {
            if (!isJpg(file.name)) {
                continue;
            }

            String relativePath = relativeParent.isEmpty() ? file.name : relativeParent + "/" + file.name;
            String persistedStatus = persistedStatuses.get(relativePath);
            String normalizedStatus = normalizeStatus(persistedStatus);
            String stem = getStem(file.name).toLowerCase(Locale.ROOT);
            ArrayList<DocumentRef> rawFiles = rawByStem.containsKey(stem)
                    ? new ArrayList<>(rawByStem.get(stem))
                    : new ArrayList<>();
            sink.add(new PhotoEntry(file.uri, file.name, relativePath, rawFiles, normalizedStatus));
        }

        for (DocumentNode directory : directories) {
            String nextRelative = relativeParent.isEmpty() ? directory.name : relativeParent + "/" + directory.name;
            scanDirectory(treeUri, directory.uri, nextRelative, sink);
        }
    }

    private String describeTree(Uri treeUri) {
        try {
            Uri rootUri = DocumentsContract.buildDocumentUriUsingTree(
                    treeUri,
                    DocumentsContract.getTreeDocumentId(treeUri)
            );
            try (Cursor cursor = getContentResolver().query(
                    rootUri,
                    new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                    null,
                    null,
                    null
            )) {
                if (cursor != null && cursor.moveToFirst()) {
                    String displayName = cursor.getString(0);
                    if (!TextUtils.isEmpty(displayName)) {
                        return "当前目录: " + displayName;
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return "当前目录: " + treeUri;
    }

    private void moveSelection(int delta) {
        if (entries.isEmpty()) {
            return;
        }
        int target = currentIndex < 0 ? 0 : currentIndex + delta;
        if (target < 0) {
            target = 0;
        }
        if (target >= entries.size()) {
            target = entries.size() - 1;
        }
        showEntry(target);
    }

    private boolean handlePreviewSwipe(MotionEvent event) {
        if (entries.isEmpty()) {
            return false;
        }

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                swipeStartX = event.getX();
                swipeStartY = event.getY();
                return true;
            case MotionEvent.ACTION_UP:
                float deltaX = event.getX() - swipeStartX;
                float deltaY = event.getY() - swipeStartY;
                float minDistance = dpToPx(SWIPE_TRIGGER_DISTANCE_DP);
                float maxOffAxis = dpToPx(SWIPE_MAX_OFF_AXIS_DP);
                if (Math.abs(deltaX) >= minDistance && Math.abs(deltaY) <= maxOffAxis) {
                    if (deltaX < 0) {
                        moveSelection(1);
                    } else {
                        moveSelection(-1);
                    }
                    return true;
                }
                return false;
            default:
                return false;
        }
    }

    private float dpToPx(float dp) {
        return dp * getResources().getDisplayMetrics().density;
    }

    private void showEntry(int index) {
        if (index < 0 || index >= entries.size()) {
            return;
        }
        currentIndex = index;
        PhotoEntry entry = entries.get(index);
        titleText.setText(entry.relativePath);
        infoText.setText(buildInfoText(entry, index));
        updateDeletedOverlay(entry);
        updateSummary();
        updateControls();
        saveState();
        loadPreview(entry.jpgUri);
        queuePreviewPrefetch(index);
    }

    private void updateDeletedOverlay(PhotoEntry entry) {
        if (entry == null) {
            deletedOverlay.setVisibility(View.GONE);
            return;
        }
        deletedOverlay.setVisibility(STATUS_DELETED.equals(entry.status) ? View.VISIBLE : View.GONE);
    }

    private String buildInfoText(PhotoEntry entry, int index) {
        StringBuilder builder = new StringBuilder();
        builder.append("进度: ").append(index + 1).append(" / ").append(entries.size()).append('\n');
        builder.append("状态: ").append(statusLabel(entry.status)).append('\n');
        builder.append("JPG: ").append(entry.fileName).append('\n');
        builder.append("路径: ").append(entry.relativePath).append('\n');
        builder.append("匹配 RAW: ").append(entry.rawFiles.size()).append(" 个");

        if (!entry.rawFiles.isEmpty()) {
            builder.append('\n');
            for (DocumentRef rawFile : entry.rawFiles) {
                builder.append(" - ").append(rawFile.name).append('\n');
            }
            builder.setLength(builder.length() - 1);
        }

        if (STATUS_DELETED.equals(entry.status)) {
            builder.append('\n').append("提示: 当前只是标记删除，点“删除已标记”后才会真正删除。");
        }

        return builder.toString();
    }

    private void loadPreview(Uri imageUri) {
        String cacheKey = imageUri.toString();
        Bitmap cachedBitmap = getCachedPreview(cacheKey);
        if (cachedBitmap != null) {
            previewRequestId++;
            previewProgress.setVisibility(View.GONE);
            previewImage.setImageBitmap(cachedBitmap);
            previewPlaceholder.setVisibility(View.GONE);
            if (currentIndex >= 0 && currentIndex < entries.size()) {
                updateDeletedOverlay(entries.get(currentIndex));
            } else {
                deletedOverlay.setVisibility(View.GONE);
            }
            return;
        }

        final int requestId = ++previewRequestId;
        final int sessionId = previewSessionId;
        previewProgress.setVisibility(View.VISIBLE);
        previewPlaceholder.setVisibility(View.VISIBLE);
        previewPlaceholder.setText("正在加载预览...");
        previewImage.setImageBitmap(null);
        enqueuePreviewRequest(imageUri, cacheKey, requestId, sessionId, 0, true);
    }

    private Bitmap decodeBitmap(Uri imageUri, int reqWidth, int reqHeight) {
        ContentResolver resolver = getContentResolver();
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;

        try (InputStream stream = resolver.openInputStream(imageUri)) {
            if (stream == null) {
                return null;
            }
            BitmapFactory.decodeStream(stream, null, bounds);
        } catch (IOException e) {
            return null;
        }

        BitmapFactory.Options decode = new BitmapFactory.Options();
        decode.inSampleSize = calculateInSampleSize(bounds, reqWidth, reqHeight);
        decode.inPreferredConfig = Bitmap.Config.ARGB_8888;

        try (InputStream stream = resolver.openInputStream(imageUri)) {
            if (stream == null) {
                return null;
            }
            return BitmapFactory.decodeStream(stream, null, decode);
        } catch (IOException e) {
            return null;
        }
    }

    private int calculateInSampleSize(BitmapFactory.Options options, int reqWidth, int reqHeight) {
        int height = options.outHeight;
        int width = options.outWidth;
        int sampleSize = 1;

        if (height > reqHeight || width > reqWidth) {
            int halfHeight = height / 2;
            int halfWidth = width / 2;
            while ((halfHeight / sampleSize) >= reqHeight && (halfWidth / sampleSize) >= reqWidth) {
                sampleSize *= 2;
            }
        }
        return Math.max(1, sampleSize);
    }

    private void queuePreviewPrefetch(int centerIndex) {
        if (entries.isEmpty()) {
            return;
        }

        int sessionId = previewSessionId;
        for (int offset = 1; offset <= PREVIEW_LOOKAHEAD; offset++) {
            int index = centerIndex + offset;
            if (index < 0 || index >= entries.size()) {
                break;
            }
            PhotoEntry entry = entries.get(index);
            enqueuePreviewRequest(
                    entry.jpgUri,
                    entry.jpgUri.toString(),
                    0,
                    sessionId,
                    10 + offset,
                    false
            );
        }

        for (int offset = 1; offset <= PREVIEW_BACKTRACK; offset++) {
            int index = centerIndex - offset;
            if (index < 0 || index >= entries.size()) {
                break;
            }
            PhotoEntry entry = entries.get(index);
            enqueuePreviewRequest(
                    entry.jpgUri,
                    entry.jpgUri.toString(),
                    0,
                    sessionId,
                    30 + offset,
                    false
            );
        }
    }

    private void enqueuePreviewRequest(Uri imageUri, String cacheKey, int requestId, int sessionId, int priority, boolean force) {
        synchronized (previewCache) {
            if (previewCache.containsKey(cacheKey)) {
                return;
            }
        }
        synchronized (queuedPreviewPaths) {
            if (queuedPreviewPaths.contains(cacheKey) && !force) {
                return;
            }
            queuedPreviewPaths.add(cacheKey);
        }
        previewExecutor.execute(new PreviewTask(++previewTaskId, priority, requestId, sessionId, imageUri, cacheKey));
    }

    private Bitmap getCachedPreview(String cacheKey) {
        synchronized (previewCache) {
            return previewCache.get(cacheKey);
        }
    }

    private void storeCachedPreview(String cacheKey, Bitmap bitmap) {
        synchronized (previewCache) {
            previewCache.put(cacheKey, bitmap);
        }
    }

    private void clearPreviewPipeline() {
        previewSessionId++;
        previewRequestId++;
        synchronized (previewCache) {
            previewCache.clear();
        }
        synchronized (deletedThumbCache) {
            deletedThumbCache.clear();
        }
        synchronized (queuedPreviewPaths) {
            queuedPreviewPaths.clear();
        }
        previewExecutor.getQueue().clear();
    }

    private void onPreviewDecoded(PreviewTask task, Bitmap bitmap) {
        synchronized (queuedPreviewPaths) {
            queuedPreviewPaths.remove(task.cacheKey);
        }
        if (task.sessionId != previewSessionId) {
            return;
        }
        if (bitmap != null) {
            storeCachedPreview(task.cacheKey, bitmap);
        }
        if (task.requestId != previewRequestId) {
            return;
        }

        previewProgress.setVisibility(View.GONE);
        if (bitmap != null) {
            previewImage.setImageBitmap(bitmap);
            previewPlaceholder.setVisibility(View.GONE);
        } else {
            previewImage.setImageBitmap(null);
            previewPlaceholder.setVisibility(View.VISIBLE);
            previewPlaceholder.setText("预览加载失败");
        }
        if (currentIndex >= 0 && currentIndex < entries.size()) {
            updateDeletedOverlay(entries.get(currentIndex));
        } else {
            deletedOverlay.setVisibility(View.GONE);
        }
    }

    private void deleteCurrent() {
        if (currentIndex < 0 || currentIndex >= entries.size()) {
            return;
        }

        PhotoEntry entry = entries.get(currentIndex);
        if (STATUS_DELETED.equals(entry.status)) {
            advanceToNextNonDeleted();
            return;
        }

        entry.status = STATUS_DELETED;
        saveState();
        updateSummary();
        showEntry(currentIndex);
        advanceToNextNonDeleted();
    }

    private void restoreCurrent() {
        if (currentIndex < 0 || currentIndex >= entries.size()) {
            return;
        }

        PhotoEntry entry = entries.get(currentIndex);
        if (!STATUS_DELETED.equals(entry.status)) {
            return;
        }

        entry.status = STATUS_PENDING;
        saveState();
        showEntry(currentIndex);
    }

    private void advanceToNextNonDeleted() {
        if (entries.isEmpty()) {
            updateControls();
            return;
        }

        int start = Math.max(currentIndex, 0);
        for (int index = start + 1; index < entries.size(); index++) {
            if (!STATUS_DELETED.equals(entries.get(index).status)) {
                showEntry(index);
                return;
            }
        }

        for (int index = 0; index < entries.size(); index++) {
            if (!STATUS_DELETED.equals(entries.get(index).status)) {
                showEntry(index);
                return;
            }
        }

        showEntry(start);
    }

    private void confirmDeleteSelected(Set<String> relativePaths) {
        int deleteCount = 0;
        for (PhotoEntry entry : entries) {
            if (relativePaths.contains(entry.relativePath) && STATUS_DELETED.equals(entry.status)) {
                deleteCount += 1;
            }
        }
        if (deleteCount == 0) {
            return;
        }

        new AlertDialog.Builder(this)
                .setTitle("删除确认")
                .setMessage("将永久删除已选择照片及其匹配 RAW，共 " + deleteCount + " 组。继续吗？")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (dialog, which) -> commitSelectedDelete(relativePaths))
                .show();
    }

    private void commitSelectedDelete(Set<String> relativePaths) {
        previewProgress.setVisibility(View.VISIBLE);
        previewPlaceholder.setVisibility(View.VISIBLE);
        previewPlaceholder.setText("正在删除已选择文件...");

        scanExecutor.execute(() -> {
            int groupsDeleted = 0;
            int filesDeleted = 0;
            ArrayList<String> failedItems = new ArrayList<>();
            ArrayList<PhotoEntry> survivors = new ArrayList<>();

            for (PhotoEntry entry : entries) {
                if (!STATUS_DELETED.equals(entry.status) || !relativePaths.contains(entry.relativePath)) {
                    survivors.add(entry);
                    continue;
                }

                boolean jpgDeleted = deleteDocument(entry.jpgUri);
                if (jpgDeleted) {
                    filesDeleted += 1;
                } else {
                    failedItems.add(entry.relativePath);
                }

                for (DocumentRef rawFile : entry.rawFiles) {
                    if (deleteDocument(rawFile.uri)) {
                        filesDeleted += 1;
                    } else {
                        failedItems.add(entry.relativePath + " -> " + rawFile.name);
                    }
                }

                if (jpgDeleted) {
                    groupsDeleted += 1;
                } else {
                    survivors.add(entry);
                }
            }

            final int finalGroupsDeleted = groupsDeleted;
            final int finalFilesDeleted = filesDeleted;
            final ArrayList<String> finalFailedItems = new ArrayList<>(failedItems);

            mainHandler.post(() -> {
                entries.clear();
                entries.addAll(survivors);
                updateSummary();
                if (entries.isEmpty()) {
                    currentIndex = -1;
                    clearPreviewPipeline();
                    titleText.setText("已没有剩余照片");
                    infoText.setText("当前列表中的照片已处理完成。");
                    previewImage.setImageBitmap(null);
                    previewPlaceholder.setVisibility(View.VISIBLE);
                    previewPlaceholder.setText("删除完成");
                    deletedOverlay.setVisibility(View.GONE);
                } else {
                    removeDeletedEntriesFromCache();
                    int nextIndex = Math.min(Math.max(currentIndex, 0), entries.size() - 1);
                    showEntry(nextIndex);
                }

                StringBuilder message = new StringBuilder();
                message.append("已删除 ").append(finalGroupsDeleted).append(" 组，").append(finalFilesDeleted).append(" 个文件。");
                if (!finalFailedItems.isEmpty()) {
                    message.append("\n部分文件删除失败: ").append(finalFailedItems.size()).append(" 项。");
                }
                Toast.makeText(this, message.toString(), Toast.LENGTH_LONG).show();
                saveState();
                updateControls();
                previewProgress.setVisibility(View.GONE);
            });
        });
    }

    private boolean deleteDocument(Uri documentUri) {
        try {
            return DocumentsContract.deleteDocument(getContentResolver(), documentUri);
        } catch (Exception e) {
            return false;
        }
    }

    private void updateSummary() {
        if (isScanning) {
            summaryText.setText("正在扫描照片...");
            return;
        }
        int total = entries.size();
        int deleted = countByStatus(STATUS_DELETED);
        int pending = total - deleted;
        summaryText.setText(
                "当前 " + total + " 张 | 正常 " + pending + " | 已标记删除 " + deleted
        );
    }

    private int countByStatus(String status) {
        int count = 0;
        for (PhotoEntry entry : entries) {
            if (status.equals(entry.status)) {
                count += 1;
            }
        }
        return count;
    }

    private void updateControls() {
        boolean hasSelection = currentIndex >= 0 && currentIndex < entries.size();
        boolean isDeleted = hasSelection && STATUS_DELETED.equals(entries.get(currentIndex).status);
        boolean hasDeleted = countByStatus(STATUS_DELETED) > 0;
        prevButton.setEnabled(hasSelection && currentIndex > 0);
        nextButton.setEnabled(hasSelection && currentIndex < entries.size() - 1);
        deleteButton.setEnabled(hasSelection && !isDeleted);
        restoreButton.setEnabled(isDeleted);
        viewDeletedButton.setEnabled(hasDeleted);
    }

    private void saveState() {
        SharedPreferences.Editor editor = prefs.edit();
        editor.putString(KEY_TREE_URI, currentTreeUri != null ? currentTreeUri.toString() : null);
        editor.putString(KEY_CURRENT_PATH, currentIndex >= 0 && currentIndex < entries.size()
                ? entries.get(currentIndex).relativePath
                : null);
        editor.putString(KEY_STATUSES, buildStatusesJson());
        editor.apply();
    }

    private String buildStatusesJson() {
        JSONObject object = new JSONObject();
        for (PhotoEntry entry : entries) {
            if (!STATUS_PENDING.equals(entry.status)) {
                try {
                    object.put(entry.relativePath, entry.status);
                } catch (JSONException ignored) {
                }
            }
        }
        return object.toString();
    }

    private Map<String, String> loadPersistedStatuses() {
        Map<String, String> statuses = new HashMap<>();
        String json = prefs.getString(KEY_STATUSES, "{}");
        try {
            JSONObject object = new JSONObject(json);
            if (object.names() == null) {
                return statuses;
            }
            for (int i = 0; i < object.names().length(); i++) {
                String key = object.names().getString(i);
                statuses.put(key, normalizeStatus(object.optString(key)));
            }
        } catch (Exception ignored) {
        }
        return statuses;
    }

    private int findIndexByRelativePath(String relativePath) {
        if (TextUtils.isEmpty(relativePath)) {
            return -1;
        }
        for (int index = 0; index < entries.size(); index++) {
            if (relativePath.equals(entries.get(index).relativePath)) {
                return index;
            }
        }
        return -1;
    }

    private int findFirstNonDeletedIndex() {
        for (int index = 0; index < entries.size(); index++) {
            if (!STATUS_DELETED.equals(entries.get(index).status)) {
                return index;
            }
        }
        return -1;
    }

    private String normalizeStatus(String status) {
        if (STATUS_DELETED.equals(status)) {
            return status;
        }
        return STATUS_PENDING;
    }

    private boolean isJpg(String fileName) {
        return JPG_EXTENSIONS.contains(getExtension(fileName));
    }

    private boolean isRaw(String fileName) {
        return RAW_EXTENSIONS.contains(getExtension(fileName));
    }

    private String getStem(String fileName) {
        int dotIndex = fileName.lastIndexOf('.');
        if (dotIndex <= 0) {
            return fileName;
        }
        return fileName.substring(0, dotIndex);
    }

    private String getExtension(String fileName) {
        int dotIndex = fileName.lastIndexOf('.');
        if (dotIndex < 0) {
            return "";
        }
        return fileName.substring(dotIndex).toLowerCase(Locale.ROOT);
    }

    private String statusLabel(String status) {
        switch (status) {
            case STATUS_DELETED:
                return "已标记删除";
            default:
                return "正常";
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        scanExecutor.shutdownNow();
        previewExecutor.shutdownNow();
        thumbnailExecutor.shutdownNow();
    }

    private void removeDeletedEntriesFromCache() {
        Set<String> liveKeys = new HashSet<>();
        for (PhotoEntry entry : entries) {
            liveKeys.add(entry.jpgUri.toString());
        }
        synchronized (previewCache) {
            previewCache.keySet().removeIf(key -> !liveKeys.contains(key));
        }
        synchronized (deletedThumbCache) {
            deletedThumbCache.keySet().removeIf(key -> !liveKeys.contains(key));
        }
        synchronized (queuedPreviewPaths) {
            queuedPreviewPaths.removeIf(key -> !liveKeys.contains(key));
        }
    }

    private void showDeletedItemsDialog() {
        ArrayList<PhotoEntry> deletedEntries = new ArrayList<>();
        for (PhotoEntry entry : entries) {
            if (STATUS_DELETED.equals(entry.status)) {
                deletedEntries.add(entry);
            }
        }
        if (deletedEntries.isEmpty()) {
            Toast.makeText(this, "当前没有已标记删除的照片。", Toast.LENGTH_SHORT).show();
            return;
        }

        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_deleted_items, null, false);
        GridView gridView = dialogView.findViewById(R.id.grid_deleted_items);
        TextView hintText = dialogView.findViewById(R.id.text_deleted_hint);
        Button cancelButton = dialogView.findViewById(R.id.button_deleted_cancel);
        Button restoreSelectedButton = dialogView.findViewById(R.id.button_deleted_restore);
        Button commitDeletedButton = dialogView.findViewById(R.id.button_deleted_commit);
        Button selectAllButton = dialogView.findViewById(R.id.button_deleted_select_all);
        Button clearSelectionButton = dialogView.findViewById(R.id.button_deleted_clear_selection);

        DeletedItemsAdapter adapter = new DeletedItemsAdapter(deletedEntries);
        gridView.setAdapter(adapter);
        hintText.setText(buildDeletedDialogHint(deletedEntries.size(), 0));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(dialogView)
                .create();

        restoreSelectedButton.setEnabled(false);
        commitDeletedButton.setEnabled(false);
        gridView.setOnItemClickListener((parent, view, position, id) -> {
            adapter.toggleSelection(position);
            boolean hasSelection = adapter.getSelectedCount() > 0;
            restoreSelectedButton.setEnabled(hasSelection);
            commitDeletedButton.setEnabled(hasSelection);
            hintText.setText(buildDeletedDialogHint(deletedEntries.size(), adapter.getSelectedCount()));
        });
        gridView.setOnItemLongClickListener((parent, view, position, id) -> {
            showDeletedPreviewDialog(deletedEntries.get(position));
            return true;
        });

        selectAllButton.setOnClickListener(v -> {
            adapter.selectAll();
            boolean hasSelection = adapter.getSelectedCount() > 0;
            restoreSelectedButton.setEnabled(hasSelection);
            commitDeletedButton.setEnabled(hasSelection);
            hintText.setText(buildDeletedDialogHint(deletedEntries.size(), adapter.getSelectedCount()));
        });

        clearSelectionButton.setOnClickListener(v -> {
            adapter.clearSelection();
            restoreSelectedButton.setEnabled(false);
            commitDeletedButton.setEnabled(false);
            hintText.setText(buildDeletedDialogHint(deletedEntries.size(), 0));
        });

        cancelButton.setOnClickListener(v -> dialog.dismiss());
        restoreSelectedButton.setOnClickListener(v -> {
            int restoredCount = restoreDeletedEntries(adapter.getSelectedRelativePaths());
            if (restoredCount > 0) {
                Toast.makeText(this, "已恢复 " + restoredCount + " 张照片。", Toast.LENGTH_SHORT).show();
            }
            dialog.dismiss();
        });
        commitDeletedButton.setOnClickListener(v -> {
            Set<String> selectedPaths = adapter.getSelectedRelativePaths();
            if (selectedPaths.isEmpty()) {
                return;
            }
            dialog.dismiss();
            confirmDeleteSelected(selectedPaths);
        });

        dialog.show();
    }

    private int restoreDeletedEntries(Set<String> relativePaths) {
        if (relativePaths.isEmpty()) {
            return 0;
        }

        int restoredCount = 0;
        int selectedIndex = currentIndex;
        for (PhotoEntry entry : entries) {
            if (relativePaths.contains(entry.relativePath) && STATUS_DELETED.equals(entry.status)) {
                entry.status = STATUS_PENDING;
                restoredCount += 1;
            }
        }

        saveState();
        updateSummary();
        updateControls();

        if (selectedIndex >= 0 && selectedIndex < entries.size()) {
            showEntry(selectedIndex);
        } else if (!entries.isEmpty()) {
            showEntry(0);
        }
        return restoredCount;
    }

    private String buildDeletedDialogHint(int totalCount, int selectedCount) {
        return "已标记删除 " + totalCount + " 张，已选择 " + selectedCount + " 张。单击多选，长按看大图。";
    }

    private void showDeletedPreviewDialog(PhotoEntry entry) {
        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_deleted_preview, null, false);
        ImageView imageView = dialogView.findViewById(R.id.image_deleted_preview_large);
        ProgressBar progressBar = dialogView.findViewById(R.id.progress_deleted_preview_large);
        TextView nameText = dialogView.findViewById(R.id.text_deleted_preview_name);
        TextView metaText = dialogView.findViewById(R.id.text_deleted_preview_meta);

        nameText.setText(entry.fileName);
        metaText.setText(entry.relativePath + "\nRAW " + entry.rawFiles.size() + " 个");

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(dialogView)
                .create();
        dialog.show();

        Bitmap cached = getCachedPreview(entry.jpgUri.toString());
        if (cached != null) {
            imageView.setImageBitmap(cached);
            progressBar.setVisibility(View.GONE);
            return;
        }

        thumbnailExecutor.execute(() -> {
            Bitmap bitmap = decodeBitmap(entry.jpgUri, 2200, 2200);
            if (bitmap != null) {
                storeCachedPreview(entry.jpgUri.toString(), bitmap);
            }
            mainHandler.post(() -> {
                if (!dialog.isShowing()) {
                    return;
                }
                progressBar.setVisibility(View.GONE);
                if (bitmap != null) {
                    imageView.setImageBitmap(bitmap);
                } else {
                    Toast.makeText(this, "大图预览加载失败", Toast.LENGTH_SHORT).show();
                }
            });
        });
    }

    private Bitmap getDeletedThumb(String cacheKey) {
        synchronized (deletedThumbCache) {
            return deletedThumbCache.get(cacheKey);
        }
    }

    private void putDeletedThumb(String cacheKey, Bitmap bitmap) {
        synchronized (deletedThumbCache) {
            deletedThumbCache.put(cacheKey, bitmap);
        }
    }

    private static final class DocumentNode {
        final Uri uri;
        final String name;
        final String mimeType;

        DocumentNode(Uri uri, String name, String mimeType) {
            this.uri = uri;
            this.name = name == null ? "" : name;
            this.mimeType = mimeType;
        }
    }

    private static final class DocumentRef {
        final Uri uri;
        final String name;

        DocumentRef(Uri uri, String name) {
            this.uri = uri;
            this.name = name == null ? "" : name;
        }
    }

    private static final class PhotoEntry {
        final Uri jpgUri;
        final String fileName;
        final String relativePath;
        final ArrayList<DocumentRef> rawFiles;
        String status;

        PhotoEntry(Uri jpgUri, String fileName, String relativePath, ArrayList<DocumentRef> rawFiles, String status) {
            this.jpgUri = jpgUri;
            this.fileName = fileName;
            this.relativePath = relativePath;
            this.rawFiles = rawFiles;
            this.status = status;
        }
    }

    private static final class ScanResult {
        final ArrayList<PhotoEntry> entries = new ArrayList<>();
        String folderLabel = "尚未选择目录";
        String errorMessage;
    }

    private final class PreviewTask implements Runnable, Comparable<PreviewTask> {
        final int taskId;
        final int priority;
        final int requestId;
        final int sessionId;
        final Uri imageUri;
        final String cacheKey;

        PreviewTask(int taskId, int priority, int requestId, int sessionId, Uri imageUri, String cacheKey) {
            this.taskId = taskId;
            this.priority = priority;
            this.requestId = requestId;
            this.sessionId = sessionId;
            this.imageUri = imageUri;
            this.cacheKey = cacheKey;
        }

        @Override
        public void run() {
            Bitmap bitmap = getCachedPreview(cacheKey);
            if (bitmap == null) {
                bitmap = decodeBitmap(imageUri, 1600, 1600);
            }
            final Bitmap finalBitmap = bitmap;
            mainHandler.post(() -> onPreviewDecoded(this, finalBitmap));
        }

        @Override
        public int compareTo(PreviewTask other) {
            int byPriority = Integer.compare(this.priority, other.priority);
            if (byPriority != 0) {
                return byPriority;
            }
            return Integer.compare(this.taskId, other.taskId);
        }
    }

    private final class DeletedItemsAdapter extends BaseAdapter {
        private final ArrayList<PhotoEntry> deletedEntries;
        private final Set<String> selectedRelativePaths = new HashSet<>();

        DeletedItemsAdapter(ArrayList<PhotoEntry> deletedEntries) {
            this.deletedEntries = deletedEntries;
        }

        @Override
        public int getCount() {
            return deletedEntries.size();
        }

        @Override
        public Object getItem(int position) {
            return deletedEntries.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            DeletedItemViewHolder holder;
            if (convertView == null) {
                convertView = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_deleted_thumbnail, parent, false);
                holder = new DeletedItemViewHolder(convertView);
                convertView.setTag(holder);
            } else {
                holder = (DeletedItemViewHolder) convertView.getTag();
            }

            PhotoEntry entry = deletedEntries.get(position);
            boolean isSelected = selectedRelativePaths.contains(entry.relativePath);
            holder.nameText.setText(entry.fileName);
            holder.metaText.setText(entry.relativePath + "\nRAW " + entry.rawFiles.size() + " 个");
            holder.checkBox.setChecked(isSelected);
            holder.itemView.setAlpha(isSelected ? 1.0f : 0.88f);
            holder.imageView.setTag(entry.relativePath);

            Bitmap cached = getDeletedThumb(entry.jpgUri.toString());
            if (cached != null) {
                holder.imageView.setImageBitmap(cached);
            } else {
                holder.imageView.setImageDrawable(null);
                thumbnailExecutor.execute(() -> {
                    Bitmap bitmap = decodeBitmap(entry.jpgUri, DELETED_THUMB_SIZE, DELETED_THUMB_SIZE);
                    if (bitmap != null) {
                        putDeletedThumb(entry.jpgUri.toString(), bitmap);
                    }
                    mainHandler.post(() -> {
                        if (!entry.relativePath.equals(holder.imageView.getTag())) {
                            return;
                        }
                        if (bitmap != null) {
                            holder.imageView.setImageBitmap(bitmap);
                        }
                    });
                });
            }
            return convertView;
        }

        void toggleSelection(int position) {
            PhotoEntry entry = deletedEntries.get(position);
            if (selectedRelativePaths.contains(entry.relativePath)) {
                selectedRelativePaths.remove(entry.relativePath);
            } else {
                selectedRelativePaths.add(entry.relativePath);
            }
            notifyDataSetChanged();
        }

        void selectAll() {
            selectedRelativePaths.clear();
            for (PhotoEntry entry : deletedEntries) {
                selectedRelativePaths.add(entry.relativePath);
            }
            notifyDataSetChanged();
        }

        void clearSelection() {
            selectedRelativePaths.clear();
            notifyDataSetChanged();
        }

        int getSelectedCount() {
            return selectedRelativePaths.size();
        }

        Set<String> getSelectedRelativePaths() {
            return new HashSet<>(selectedRelativePaths);
        }
    }

    private static final class DeletedItemViewHolder {
        final View itemView;
        final ImageView imageView;
        final CheckBox checkBox;
        final TextView nameText;
        final TextView metaText;

        DeletedItemViewHolder(View itemView) {
            this.itemView = itemView;
            this.imageView = itemView.findViewById(R.id.image_deleted_thumb);
            this.checkBox = itemView.findViewById(R.id.check_deleted_selected);
            this.nameText = itemView.findViewById(R.id.text_deleted_name);
            this.metaText = itemView.findViewById(R.id.text_deleted_meta);
        }
    }
}
