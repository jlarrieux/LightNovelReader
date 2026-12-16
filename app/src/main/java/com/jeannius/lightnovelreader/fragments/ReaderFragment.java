package com.jeannius.lightnovelreader.fragments;

import static com.jeannius.lightnovelreader.SaverLoaderUtils.loadFromLocal;
import static com.jeannius.lightnovelreader.SaverLoaderUtils.loadSetFromLocal;
import static com.jeannius.lightnovelreader.SaverLoaderUtils.saveLocally;

import android.Manifest;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.speech.tts.TextToSpeech;
import android.view.inputmethod.EditorInfo;
import android.widget.ImageButton;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.ActivityOptionsCompat;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.jeannius.lightnovelreader.JeanniusLogger;
import com.jeannius.lightnovelreader.R;
import com.jeannius.lightnovelreader.TtsUtteranceListener;
import com.jeannius.lightnovelreader.URLHandler;
import com.jeannius.lightnovelreader.database.NovelDatabaseHelper;
import com.jeannius.lightnovelreader.model.Novel;
import com.jeannius.lightnovelreader.reader.ChapterUrlValidator;
import com.jeannius.lightnovelreader.reader.ReaderSession;
import com.jeannius.lightnovelreader.sync.ChapterLabelExtractor;
import com.jeannius.lightnovelreader.utils.CloudBackupManager;
import com.google.android.gms.auth.api.signin.GoogleSignIn;
import com.google.android.gms.auth.api.signin.GoogleSignInAccount;
import com.jeannius.lightnovelreader.tts.AudioCacheManager;
import com.jeannius.lightnovelreader.tts.CachedPlaybackCoordinator;
import com.jeannius.lightnovelreader.tts.TtsJobClient;
import com.jeannius.lightnovelreader.tts.ChapterPrefetcher;
import com.jeannius.lightnovelreader.tts.NextChapterCandidate;
import com.jeannius.lightnovelreader.tts.PlaybackServiceLifecycle;
import com.jeannius.lightnovelreader.tts.ReaderChapterHandoff;
import com.jeannius.lightnovelreader.tts.TtsOfflineQueue;
import com.jeannius.lightnovelreader.tts.TtsPlaybackService;
import com.jeannius.lightnovelreader.tts.TtsPlaybackState;
import com.jeannius.lightnovelreader.tts.PlaybackStateListener;
import com.jeannius.lightnovelreader.tts.TtsProviderManager;
import com.jeannius.lightnovelreader.sync.ReadingPositionRepository;
import com.jeannius.lightnovelreader.sync.ReaderPositionRestorePolicy;

import androidx.core.app.NotificationManagerCompat;
import com.jeannius.lightnovelreader.webparser.WebParserResponse;

import java.io.File;
import java.net.URL;
import java.util.List;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicLong;

public class ReaderFragment extends Fragment {

    private static final AtomicLong PLAYBACK_REQUEST_SEQUENCE = new AtomicLong();
    
    private static final String CURRENT_LINK_FILE_NAME = "currentLinkFileName";
    private static final String NEXT_LINK_FILE_NAME = "nextLinkFileName";
    private static final String PREVIOUS_LINK_FILE_NAME = "previousLinkFileName";
    private static final String READER_CONTENT_CACHE = "readerContentCache";
    private static final String STATE_CURRENT_LINK = "state_current_link";
    private static final String STATE_NEXT_LINK = "state_next_link";
    private static final String STATE_PREVIOUS_LINK = "state_previous_link";
    private static final String STATE_NOVEL_ID = "state_novel_id";
    private static final String STATE_REPLAY_COPY_ID = "state_replay_copy_id";
    private static final String STATE_LAST_READ_DATE = "state_last_read_date";
    private static final String FREE_WEB_NOVEL_SYNONYMS = "freeWebNovelSynonyms";
    private static final String BLOCKED_STRINGS = "blockedStrings";
    
    private EditText urlEditText;
    private EditText fullTextEditText;
    private Button speakButton;
    private Button nextButton;
    private Button previousButton;
    private Button toggleNotesButton;
    private EditText personalNotesEditText;
    private Button saveNotesButton;
    private LinearLayout loadingLayout;
    private TextView loadingText;
    
    private String currentLink = "";
    private String latestSavedPositionUrl = "";
    private String nextLink = "";
    private String previousLink = "";
    private String titleAndHost = "";
    private StringBuffer tempText;
    private long displayedNovelId;
    private long displayedChapterLastReadDate;
    private boolean savedPositionReconciliationAttempted;
    private boolean replayCopySession;
    private boolean replayCopyInvalidIdentity;
    private boolean replayCopyActive;
    private boolean replayCopyLoadPending;
    private boolean replayCopyStateReady;
    private boolean replayCopyCandidateCleared;
    private boolean replayCopyRowLoaded;
    private boolean replayCopyErrorShown;
    private long replayCopyId;
    private ReaderSession readerSession = ReaderSession.canonical();
    
    private TextToSpeech t1;
    private TtsUtteranceListener ttsUtteranceListener;
    private Set<String> freeNovelSynonyms = new HashSet<>();
    private Set<String> blockedStringsSet = new HashSet<>();
    
    private ActivityResultLauncher<Intent> startForResult;
    private NovelDatabaseHelper databaseHelper;
    private Novel currentNovel;
    private CloudBackupManager cloudBackupManager;
    private boolean launchTtsAfterLoad = false;
    private TtsProviderManager ttsProviderManager;
    private TtsOfflineQueue.StateListener stateListener;
    private TtsJobClient.OfflineQueueLease offlineQueueLease;
    private ChapterPrefetcher prefetcher;
    private final ReaderChapterHandoff chapterHandoff = new ReaderChapterHandoff();
    private boolean clearServiceCandidateOnBind;
    private ReadingPositionRepository readingPositionRepository;

    private TtsPlaybackService playbackService;
    private boolean serviceBound = false;
    private boolean serviceBindRequested = false;
    private Context playbackServiceBindingContext;
    private boolean playbackViewDestroyed;
    private long currentPlaybackRequestId;
    private long pendingPreparationCancellationId;
    private long deferredPreparationRequestId;
    private Runnable deferredPreparationWork;
    private String pendingPlaybackChapterUrl;
    private String pendingPlaybackCacheKey;
    private long pendingPlaybackRequestId;
    private PlaybackStateListener playbackStateListener;
    private LinearLayout playbackControlBar;
    private ImageButton playPauseButton;
    private Button skipBackwardButton;
    private Button skipForwardButton;
    private Button speedButton;
    private ImageButton sleepButton;
    private TextView playbackTimeText;
    private ProgressBar playbackProgress;
    private TextView awaitingText;
    private Float pendingPickerSpeed = null;
    private final CachedPlaybackCoordinator cachedPlaybackCoordinator =
            new CachedPlaybackCoordinator();
    private CompletableFuture<File> cachedPlayFuture;
    private CompletableFuture<File> playbackDownloadFuture;

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            TtsPlaybackService.LocalBinder binder = (TtsPlaybackService.LocalBinder) service;
            playbackService = binder.getService();
            serviceBound = true;
            if (pendingPreparationCancellationId != 0L) {
                long requestId = pendingPreparationCancellationId;
                pendingPreparationCancellationId = 0L;
                playbackService.cancelPlaybackPreparation(requestId);
                if (playbackViewDestroyed) {
                    unbindPlaybackService();
                    return;
                }
            }
            playbackService.setAudioCacheManager(TtsJobClient.getInstance(requireContext()).getAudioCacheManager());
            boolean identityAcknowledged = false;
            try {
                identityAcknowledged = playbackService.bindReaderIdentity(
                        readerSession.getReplayCopyId());
                if (clearServiceCandidateOnBind) {
                    playbackService.clearNextChapterCandidate();
                    clearServiceCandidateOnBind = false;
                }
            } catch (RuntimeException error) {
                JeanniusLogger.log("ReaderFragment: Unable to install playback identity: "
                        + error.getClass().getSimpleName());
            }
            if (replayCopySession) {
                replayCopyCandidateCleared = identityAcknowledged;
                if (identityAcknowledged) continueReplayCopyAfterCandidateClear();
                else showReplayCopyError(R.string.replay_copy_service_error);
            }
            // Drain any uncommitted picker speed before reading getSpeed, so the label
            // reflects the freshly-applied value rather than the service's prior speed.
            if (pendingPickerSpeed != null) {
                playbackService.setSpeed(pendingPickerSpeed);
                pendingPickerSpeed = null;
            }
            if (speedButton != null) {
                speedButton.setText(TtsPlaybackService.formatSpeed(playbackService.getSpeed()));
            }
            playbackStateListener = new PlaybackStateListener() {
                @Override
                public void onPlaybackStateChanged(TtsPlaybackState state, String chapterUrl) {
                    if (!isAdded()) return;
                    requireActivity().runOnUiThread(() -> {
                        updatePlaybackUI(state, chapterUrl);
                        if (state == TtsPlaybackState.PLAYING) {
                            deliverPendingCandidateToService();
                        }
                    });
                }
                @Override
                public void onPlaybackProgressChanged(String chapterUrl, long positionMs, long durationMs) {
                    if (!isAdded()) return;
                    requireActivity().runOnUiThread(() -> updateProgressUI(positionMs, durationMs));
                }
            };
            playbackService.addPlaybackStateListener(playbackStateListener);
            restorePlaybackUI();
            deliverPendingCandidateToService();
            runDeferredPreparationWork();
            playPendingAudioWhenServiceConnected();
        }
        @Override
        public void onServiceDisconnected(ComponentName name) {
            playbackService = null;
            serviceBound = false;
        }
    };
    @androidx.annotation.VisibleForTesting
    public CompletableFuture<WebParserResponse> testFuture;
    
    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        resolveReplayCopyIdentity(savedInstanceState);
        databaseHelper = NovelDatabaseHelper.getInstance(getContext());
        if (!replayCopySession) {
            cloudBackupManager = CloudBackupManager.getInstance(getContext());
            readingPositionRepository = ReadingPositionRepository.getInstance(getContext());
        }
        ttsProviderManager = new TtsProviderManager(getContext());
        
        // Initialize drive service if user is signed in
        if (!replayCopySession) {
            GoogleSignInAccount account = GoogleSignIn.getLastSignedInAccount(getContext());
            if (account != null) {
                cloudBackupManager.initializeDriveService(account);
            }
        }
        
        startForResult = registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), new ActivityResultCallback<ActivityResult>() {
            @Override
            public void onActivityResult(ActivityResult result) {
                JeanniusLogger.log("ActivityResult code: " + result.getResultCode());
            }
        });
    }
    
    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.fragment_reader, container, false);
        
        initializeViews(view);
        initializeTts();
        setupClickListeners();
        loadSavedData();

        // Only auto-load on fresh navigation, not on restore
        if (savedInstanceState == null) {
            Bundle args = getArguments();
            if (replayCopySession) {
                replayCopyLoadPending = true;
                replayCopyStateReady = true;
            } else if (args != null && args.containsKey("url")) {
                String url = args.getString("url");
                JeanniusLogger.log("ReaderFragment: Setting URL from arguments: " + url);
                urlEditText.setText(url);
                fullTextEditText.setText("");
                loadNovelContent();
            } else {
                JeanniusLogger.log("ReaderFragment: No URL argument found, using saved data");
            }
        }
        // If savedInstanceState != null, onViewStateRestored() handles restoration
        
        return view;
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        playbackViewDestroyed = false;

        // Set currentLink from args before state bootstrap so it uses the correct chapter
        if (savedInstanceState == null && !replayCopySession) {
            Bundle args = getArguments();
            if (args != null && args.containsKey("url")) {
                currentLink = args.getString("url");
            }
        }

        TtsJobClient client = TtsJobClient.getInstance(requireContext());
        offlineQueueLease = client.acquireOfflineQueueLease(requireContext());
        stateListener = (chapterUrl, state) -> {
            if (!isAdded()) return;
            if (chapterUrl.equals(currentLink)) {
                updateTtsStatusDisplay(state);
            }
        };
        client.getOfflineQueue().addStateListener(stateListener);
        if (currentLink != null && !currentLink.isEmpty()) {
            TtsOfflineQueue.TtsUiState initialState =
                    client.getOfflineQueue().getState(currentLink);
            updateTtsStatusDisplay(initialState);
        }
        ensurePrefetcher();
        playbackControlBar = view.findViewById(R.id.playback_control_bar);
        playPauseButton = view.findViewById(R.id.playback_play_pause);
        skipBackwardButton = view.findViewById(R.id.playback_skip_backward);
        skipForwardButton = view.findViewById(R.id.playback_skip_forward);
        speedButton = view.findViewById(R.id.playback_speed);
        sleepButton = view.findViewById(R.id.playback_sleep);
        playbackTimeText = view.findViewById(R.id.playback_time);
        playbackProgress = view.findViewById(R.id.playback_progress);
        awaitingText = view.findViewById(R.id.playback_awaiting_text);
        setupPlaybackControls();

        if (replayCopySession) {
            chapterHandoff.invalidate();
            if (prefetcher != null) prefetcher.cancelPrefetch();
            continueReplayCopyAfterCandidateClear();
        }
        boolean bindingRequested = requestPlaybackServiceBinding();
        if (replayCopySession && !bindingRequested) {
            showReplayCopyError(R.string.replay_copy_service_error);
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_CURRENT_LINK, currentLink);
        outState.putString(STATE_NEXT_LINK, nextLink);
        outState.putString(STATE_PREVIOUS_LINK, previousLink);
        outState.putLong(STATE_NOVEL_ID, displayedNovelId);
        outState.putLong(STATE_LAST_READ_DATE, displayedChapterLastReadDate);
        if (replayCopySession) outState.putLong(STATE_REPLAY_COPY_ID, replayCopyId);
        if (tempText != null && tempText.length() > 0 && getContext() != null) {
            saveLocally(tempText.toString(), readerContentCacheName(), getContext());
        }
    }

    @Override
    public void onViewStateRestored(@Nullable Bundle savedInstanceState) {
        super.onViewStateRestored(savedInstanceState);
        if (savedInstanceState != null) {
            if (replayCopySession) {
                if (!savedInstanceState.containsKey(STATE_REPLAY_COPY_ID)
                        || savedInstanceState.getLong(STATE_REPLAY_COPY_ID, 0L) != replayCopyId
                        || replayCopyInvalidIdentity) {
                    showReplayCopyError(R.string.replay_copy_reader_error);
                    return;
                }
                restoreReplayCopyState(savedInstanceState);
                if (currentNovel == null) return;
                replayCopyLoadPending = true;
                replayCopyStateReady = true;
                continueReplayCopyAfterCandidateClear();
                return;
            }
            savedPositionReconciliationAttempted = false;
            currentLink = savedInstanceState.getString(STATE_CURRENT_LINK, "");
            nextLink = savedInstanceState.getString(STATE_NEXT_LINK, "");
            previousLink = savedInstanceState.getString(STATE_PREVIOUS_LINK, "");
            displayedNovelId = savedInstanceState.getLong(STATE_NOVEL_ID, 0L);
            displayedChapterLastReadDate = savedInstanceState.getLong(
                    STATE_LAST_READ_DATE, 0L);

            if (getContext() != null) {
                String cachedContent = loadFromLocal(readerContentCacheName(), getContext());
                tempText = cachedContent.isEmpty() ? null : new StringBuffer(cachedContent);
                fullTextEditText.setText(cachedContent);
            }

            urlEditText.setText(currentLink);
            nextButton.setEnabled(!nextLink.isEmpty());
            previousButton.setEnabled(!previousLink.isEmpty());
            if (!currentLink.isEmpty()) {
                TtsOfflineQueue.TtsUiState restoredState =
                        TtsJobClient.getInstance(requireContext())
                                .getOfflineQueue().getState(currentLink);
                updateTtsStatusDisplay(restoredState);
            }

            bindRestoredNovelById(displayedNovelId);
            reconcileSavedPositionIfNewer();
        }
    }

    private void bindRestoredNovelById(long novelId) {
        currentNovel = null;
        titleAndHost = "";
        personalNotesEditText.setText("");
        if (novelId <= 0) return;

        Novel novel;
        try {
            novel = readerSession.isReplayCopySession()
                    ? (readerSession.shouldRestoreReplayRow(novelId)
                    ? databaseHelper.getReplayCopyById(novelId) : null)
                    : databaseHelper.getNovelById(novelId);
        } catch (RuntimeException error) {
            JeanniusLogger.log("ReaderFragment: Unable to restore novel binding: "
                    + error.getClass().getSimpleName());
            return;
        }
        if (novel == null) return;

        currentNovel = novel;
        try {
            URL url = new URL(currentLink);
            titleAndHost = novel.getTitle() + " - " + url.getHost();
        } catch (Exception error) {
            JeanniusLogger.log("ReaderFragment: Unable to restore notes title: "
                    + error.getClass().getSimpleName());
        }
        if (replayCopySession) {
            personalNotesEditText.setText("");
            configureCopyNotesUi();
        } else {
            String notes = novel.getPersonalNotes();
            personalNotesEditText.setText(notes == null ? "" : notes);
        }
    }

    private void reconcileSavedPositionIfNewer() {
        if (replayCopySession) return;
        if (savedPositionReconciliationAttempted || getContext() == null) return;

        latestSavedPositionUrl = loadFromLocal(CURRENT_LINK_FILE_NAME, getContext());
        Novel savedPositionNovel = null;
        if (latestSavedPositionUrl != null && !latestSavedPositionUrl.isEmpty()) {
            try {
                savedPositionNovel = databaseHelper.getNovelByUrl(latestSavedPositionUrl);
            } catch (RuntimeException error) {
                JeanniusLogger.log("ReaderFragment: Unable to resolve saved position: "
                        + error.getClass().getSimpleName());
                return;
            }
        }

        long savedPositionNovelId = savedPositionNovel == null
                ? 0L : savedPositionNovel.getId();
        long savedPositionLastReadDate = savedPositionNovel == null
                ? 0L : savedPositionNovel.getLastReadDate();
        if (!ReaderPositionRestorePolicy.shouldReconcileSavedPosition(
                true, false, currentLink, latestSavedPositionUrl, displayedNovelId,
                savedPositionNovelId, displayedChapterLastReadDate,
                savedPositionLastReadDate)) {
            return;
        }
        if (!isValidURL(latestSavedPositionUrl)) return;

        ReaderRestorationSnapshot restorationFallback = captureRestorationSnapshot();
        savedPositionReconciliationAttempted = true;
        urlEditText.setText(latestSavedPositionUrl);
        loadNovelContent(restorationFallback);
    }

    private ReaderRestorationSnapshot captureRestorationSnapshot() {
        String cachedText = tempText == null ? null : tempText.toString();
        return new ReaderRestorationSnapshot(currentLink, nextLink, previousLink,
                cachedText, currentNovel, titleAndHost,
                personalNotesEditText.getText().toString(), displayedNovelId,
                displayedChapterLastReadDate);
    }

    private void restoreReaderSnapshot(ReaderRestorationSnapshot snapshot) {
        currentLink = snapshot.currentLink;
        nextLink = snapshot.nextLink;
        previousLink = snapshot.previousLink;
        currentNovel = snapshot.currentNovel;
        titleAndHost = snapshot.titleAndHost;
        displayedNovelId = snapshot.novelId;
        displayedChapterLastReadDate = snapshot.lastReadDate;
        tempText = snapshot.cachedText == null ? null : new StringBuffer(snapshot.cachedText);

        urlEditText.setText(currentLink);
        nextButton.setEnabled(!nextLink.isEmpty());
        previousButton.setEnabled(!previousLink.isEmpty());
        fullTextEditText.setText(snapshot.cachedText == null ? "" : snapshot.cachedText);
        personalNotesEditText.setText(snapshot.notes);
        loadingLayout.setVisibility(View.GONE);
        fullTextEditText.setVisibility(View.VISIBLE);
    }

    private static final class ReaderRestorationSnapshot {
        private final String currentLink;
        private final String nextLink;
        private final String previousLink;
        private final String cachedText;
        private final Novel currentNovel;
        private final String titleAndHost;
        private final String notes;
        private final long novelId;
        private final long lastReadDate;

        private ReaderRestorationSnapshot(String currentLink, String nextLink,
                                          String previousLink, String cachedText,
                                          Novel currentNovel, String titleAndHost,
                                          String notes, long novelId, long lastReadDate) {
            this.currentLink = currentLink;
            this.nextLink = nextLink;
            this.previousLink = previousLink;
            this.cachedText = cachedText;
            this.currentNovel = currentNovel;
            this.titleAndHost = titleAndHost;
            this.notes = notes;
            this.novelId = novelId;
            this.lastReadDate = lastReadDate;
        }
    }

    private void initializeViews(View view) {
        urlEditText = view.findViewById(R.id.url);
        fullTextEditText = view.findViewById(R.id.fullText);
        speakButton = view.findViewById(R.id.button);
        nextButton = view.findViewById(R.id.next);
        previousButton = view.findViewById(R.id.previous);
        toggleNotesButton = view.findViewById(R.id.toggle_notes);
        personalNotesEditText = view.findViewById(R.id.personal_notes);
        saveNotesButton = view.findViewById(R.id.save_notes);
        loadingLayout = view.findViewById(R.id.loading_layout);
        loadingText = view.findViewById(R.id.loading_text);
    }
    
    private void initializeTts() {
        ttsUtteranceListener = new TtsUtteranceListener();
        t1 = new TextToSpeech(getContext(), new TextToSpeech.OnInitListener() {
            @Override
            public void onInit(int status) {
                if (status != TextToSpeech.ERROR) {
                    t1.setLanguage(Locale.ENGLISH);
                    t1.setOnUtteranceProgressListener(ttsUtteranceListener);
                    t1.setSpeechRate(1.7f);
                }
            }
        });
    }
    
    private void setupClickListeners() {
        if (replayCopySession) {
            urlEditText.setOnEditorActionListener((view, actionId, event) -> {
                if (actionId == EditorInfo.IME_ACTION_GO
                        || actionId == EditorInfo.IME_ACTION_DONE
                        || actionId == EditorInfo.IME_ACTION_SEND
                        || actionId == EditorInfo.IME_NULL) {
                    String chapterUrl = urlEditText.getText().toString();
                    if (!ChapterUrlValidator.isValid(chapterUrl)) {
                        urlEditText.setError(getString(R.string.replay_copy_invalid_start_url));
                        return true;
                    }
                    clearCandidateBeforeExplicitNavigation();
                    loadNovelContent();
                    return true;
                }
                return false;
            });
        }

        speakButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                if (readerSession.shouldStartManualPlayback(
                        tempText != null && tempText.length() > 0)) {
                    initiateTtsProviderFlow();
                } else {
                    if (replayCopySession && !replayCopyActive) {
                        showReplayCopyError(R.string.replay_copy_service_error);
                        return;
                    }
                    tempText = null;
                    fullTextEditText.setText("");
                    launchTtsAfterLoad = true;
                    loadNovelContent();
                }
            }
        });
        
        nextButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                executeNext();
            }
        });
        
        previousButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                executePrevious();
            }
        });
        
        toggleNotesButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleNotesSection();
            }
        });
        
        saveNotesButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                savePersonalNotes();
            }
        });
    }
    
    private void loadSavedData() {
        if (replayCopySession) {
            loadReplayCopyRow();
        } else {
            latestSavedPositionUrl = loadFromLocal(CURRENT_LINK_FILE_NAME, getContext());
            currentLink = latestSavedPositionUrl;

            // Only set URL if no URL argument was passed
            Bundle args = getArguments();
            if (args == null || !args.containsKey("url")) {
                JeanniusLogger.log("ReaderFragment: Loading saved URL: " + currentLink);
                urlEditText.setText(currentLink);
            } else {
                JeanniusLogger.log("ReaderFragment: Skipping saved URL, using argument instead");
            }

            nextLink = loadFromLocal(NEXT_LINK_FILE_NAME, getContext());
            previousLink = loadFromLocal(PREVIOUS_LINK_FILE_NAME, getContext());
        }
        freeNovelSynonyms = loadSetFromLocal(FREE_WEB_NOVEL_SYNONYMS, getContext());
        blockedStringsSet = loadSetFromLocal(BLOCKED_STRINGS, getContext());
    }

    private void resolveReplayCopyIdentity(@Nullable Bundle savedInstanceState) {
        Bundle args = getArguments();
        boolean hasArgumentId = args != null && args.containsKey("replay_copy_id");
        boolean hasRestoredId = savedInstanceState != null
                && savedInstanceState.containsKey(STATE_REPLAY_COPY_ID);
        replayCopySession = hasArgumentId || hasRestoredId;
        if (!replayCopySession) return;

        long argumentId = hasArgumentId ? args.getLong("replay_copy_id", 0L) : 0L;
        long restoredId = hasRestoredId
                ? savedInstanceState.getLong(STATE_REPLAY_COPY_ID, 0L) : 0L;
        replayCopyInvalidIdentity = (hasArgumentId && !ReaderSession.hasReplayCopyId(argumentId))
                || (hasRestoredId && !ReaderSession.hasReplayCopyId(restoredId))
                || (argumentId > 0 && restoredId > 0 && argumentId != restoredId);
        replayCopyId = restoredId > 0 ? restoredId : argumentId;
        if (!ReaderSession.hasReplayCopyId(replayCopyId)) replayCopyInvalidIdentity = true;
        readerSession = ReaderSession.replayCopy(replayCopyId);
        replayCopyLoadPending = true;
        replayCopyStateReady = savedInstanceState == null;
        chapterHandoff.invalidate();
        if (prefetcher != null) prefetcher.cancelPrefetch();
    }

    private void loadReplayCopyRow() {
        replayCopyRowLoaded = false;
        currentNovel = null;
        titleAndHost = "";
        personalNotesEditText.setText("");
        configureCopyNotesUi();
        if (replayCopyInvalidIdentity || replayCopyId <= 0) {
            showReplayCopyError(R.string.replay_copy_reader_error);
            return;
        }

        Novel replayCopy;
        try {
            replayCopy = databaseHelper.getReplayCopyById(replayCopyId);
        } catch (RuntimeException error) {
            JeanniusLogger.log("ReaderFragment: Unable to load replay copy: "
                    + error.getClass().getSimpleName());
            showReplayCopyError(R.string.replay_copy_reader_error);
            return;
        }
        if (replayCopy == null || replayCopy.getReplayStartChapterUrl() == null
                || !ChapterUrlValidator.isValid(replayCopy.getReplayStartChapterUrl())) {
            showReplayCopyError(R.string.replay_copy_reader_error);
            return;
        }

        currentNovel = replayCopy;
        replayCopyRowLoaded = true;
        currentLink = readerSession.selectInitialUrl(
                replayCopy.getUrl(), replayCopy.getReplayStartChapterUrl());
        nextLink = replayCopy.getReplayNextChapterUrl() == null
                ? "" : replayCopy.getReplayNextChapterUrl();
        previousLink = replayCopy.getReplayPreviousChapterUrl() == null
                ? "" : replayCopy.getReplayPreviousChapterUrl();
        displayedNovelId = replayCopy.getId();
        displayedChapterLastReadDate = replayCopy.getLastReadDate();
        urlEditText.setText(currentLink);
        nextButton.setEnabled(!nextLink.isEmpty());
        previousButton.setEnabled(!previousLink.isEmpty());
        fullTextEditText.setText("");
    }

    private void restoreReplayCopyState(Bundle savedInstanceState) {
        long restoredCopyId = savedInstanceState.getLong(STATE_REPLAY_COPY_ID, 0L);
        if (restoredCopyId != replayCopyId) {
            showReplayCopyError(R.string.replay_copy_reader_error);
            return;
        }

        loadReplayCopyRow();
        if (currentNovel == null) return;

        String restoredUrl = savedInstanceState.getString(STATE_CURRENT_LINK, "");
        long restoredNovelId = savedInstanceState.getLong(STATE_NOVEL_ID, 0L);
        long restoredLastReadDate = savedInstanceState.getLong(STATE_LAST_READ_DATE, 0L);
        if (restoredNovelId > 0 && restoredNovelId != replayCopyId) {
            showReplayCopyError(R.string.replay_copy_reader_error);
            return;
        }
        boolean shouldUseRestoredPosition = readerSession.shouldUseRestoredReplayPosition(
                restoredUrl, currentNovel.getUrl(), restoredNovelId, currentNovel.getId(),
                restoredLastReadDate, currentNovel.getLastReadDate());
        if (!shouldUseRestoredPosition || !ChapterUrlValidator.isValid(restoredUrl)) {
            return;
        }

        currentLink = restoredUrl;
        nextLink = savedInstanceState.getString(STATE_NEXT_LINK, "");
        previousLink = savedInstanceState.getString(STATE_PREVIOUS_LINK, "");
        displayedNovelId = replayCopyId;
        displayedChapterLastReadDate = restoredLastReadDate;
        urlEditText.setText(currentLink);
        nextButton.setEnabled(!nextLink.isEmpty());
        previousButton.setEnabled(!previousLink.isEmpty());
    }

    private void continueReplayCopyAfterCandidateClear() {
        if (!replayCopySession || !replayCopyLoadPending || !replayCopyStateReady
                || !readerSession.shouldLoadCopyAfterCandidateClear(
                serviceBound, !replayCopyCandidateCleared)) {
            return;
        }
        if (!replayCopyRowLoaded) loadReplayCopyRow();
        if (currentNovel == null || currentLink == null || currentLink.isEmpty()) return;
        replayCopyLoadPending = false;
        replayCopyActive = true;
        urlEditText.setText(currentLink);
        loadNovelContent();
    }

    private void showReplayCopyError(int messageResId) {
        replayCopyActive = false;
        replayCopyLoadPending = false;
        if (loadingLayout != null) loadingLayout.setVisibility(View.GONE);
        if (fullTextEditText != null) {
            fullTextEditText.setVisibility(View.VISIBLE);
            fullTextEditText.setText(messageResId);
        }
        if (!replayCopyErrorShown && isAdded()) {
            replayCopyErrorShown = true;
            Toast.makeText(requireContext(), messageResId, Toast.LENGTH_LONG).show();
            getParentFragmentManager().popBackStack();
        }
    }

    private void configureCopyNotesUi() {
        if (!replayCopySession || toggleNotesButton == null) return;
        toggleNotesButton.setText(R.string.replay_copy_notes_unavailable);
        toggleNotesButton.setEnabled(false);
        toggleNotesButton.setVisibility(View.VISIBLE);
        personalNotesEditText.setText("");
        personalNotesEditText.setEnabled(false);
        personalNotesEditText.setVisibility(View.GONE);
        saveNotesButton.setVisibility(View.GONE);
    }

    private String readerContentCacheName() {
        return replayCopySession
                ? READER_CONTENT_CACHE + "_replay_" + replayCopyId
                : READER_CONTENT_CACHE;
    }

    private ChapterPrefetcher ensurePrefetcher() {
        if (prefetcher == null) {
            TtsJobClient client = TtsJobClient.getInstance(requireContext());
            prefetcher = new ChapterPrefetcher(
                    requireContext(), client, client.getAudioCacheManager());
        }
        return prefetcher;
    }

    private void clearCandidateBeforeExplicitNavigation() {
        chapterHandoff.invalidate();
        if (prefetcher != null) prefetcher.cancelPrefetch();
        if (currentPlaybackRequestId != 0L) {
            failPlaybackRequest(currentPlaybackRequestId, null);
        }
        invalidateServicePrefetchForContextChange();
    }

    private void invalidateServicePrefetchForContextChange() {
        if (serviceBound && playbackService != null) {
            if (replayCopySession) replayCopyCandidateCleared = false;
            try {
                playbackService.clearNextChapterCandidate();
                clearServiceCandidateOnBind = false;
                if (replayCopySession) replayCopyCandidateCleared = true;
            } catch (RuntimeException error) {
                if (replayCopySession) {
                    showReplayCopyError(R.string.replay_copy_service_error);
                } else {
                    throw error;
                }
            }
        } else {
            clearServiceCandidateOnBind = true;
            if (replayCopySession) replayCopyCandidateCleared = false;
        }
    }

    private void invalidateServicePrefetchForProviderSelection() {
        if (currentPlaybackRequestId != 0L) {
            failPlaybackRequest(currentPlaybackRequestId, null);
        }
        cancelCachedPlayCheck();
        invalidateServicePrefetchForContextChange();
    }

    private void offerPrefetchedCandidate(long loadGeneration,
                                          NextChapterCandidate candidate) {
        if (!readerSession.shouldAcceptPrefetchedCandidate(candidate.replayCopyId)) return;
        if (!isAdded()) return;
        android.app.Activity activity = getActivity();
        if (activity == null) return;
        activity.runOnUiThread(() -> {
            if (!isAdded() || !chapterHandoff.acceptCandidate(loadGeneration, candidate)) {
                return;
            }
            deliverPendingCandidateToService();
        });
    }

    private void deliverPendingCandidateToService() {
        if (!serviceBound || playbackService == null) return;
        NextChapterCandidate candidate = chapterHandoff.pendingCandidate();
        if (candidate == null) return;
        if (!readerSession.shouldDeliverPrefetchedCandidate(serviceBound,
                candidate.replayCopyId, playbackService.getPlayingReplayCopyId())) return;
        long loadGeneration = chapterHandoff.pendingGeneration();
        if (!chapterHandoff.isCurrent(loadGeneration, candidate.sourceChapterUrl,
                candidate.chapterUrl)) {
            chapterHandoff.completeDelivery(candidate);
            return;
        }
        if (playbackService.setNextChapterCandidate(candidate)) {
            chapterHandoff.completeDelivery(candidate);
        }
    }
    
    private void loadNovelContent() {
        loadNovelContent(null);
    }

    private void loadNovelContent(@Nullable ReaderRestorationSnapshot restorationFallback) {
        if (replayCopySession && !replayCopyActive) {
            showReplayCopyError(R.string.replay_copy_service_error);
            return;
        }
        cancelCachedPlayCheck();
        String url = urlEditText.getText().toString();
        if (url.isEmpty()) {
            launchTtsAfterLoad = false;
            toastUser("URL cannot be empty");
            return;
        }
        if (!ChapterUrlValidator.isValid(url)) {
            launchTtsAfterLoad = false;
            JeanniusLogger.log("NOT VALID", url);
            toastUser(String.format("%s is not a valid URL", url));
            return;
        }

        if (replayCopySession && serviceBound) {
            invalidateServicePrefetchForContextChange();
            if (!replayCopyCandidateCleared) return;
        }
        long loadGeneration = chapterHandoff.beginLoad(url);
        if (prefetcher != null) prefetcher.cancelPrefetch();
        if (currentPlaybackRequestId != 0L) {
            failPlaybackRequest(currentPlaybackRequestId, null);
        }
        if (!replayCopySession) invalidateServicePrefetchForContextChange();
        if (replayCopySession && !replayCopyActive) return;
        
        // Show loading spinner and hide text
        loadingLayout.setVisibility(View.VISIBLE);
        fullTextEditText.setVisibility(View.GONE);
        loadingText.setText("Loading novel content...");
        
        CompletableFuture<WebParserResponse> future;
        try {
            future = testFuture != null
                    ? testFuture
                    : URLHandler.getInstance().handleURL(url, freeNovelSynonyms, blockedStringsSet);
        } catch (RuntimeException error) {
            if (restorationFallback != null) {
                restoreReaderSnapshot(restorationFallback);
                JeanniusLogger.log("ReaderFragment: Saved-position open failed before request: "
                        + error.getClass().getSimpleName());
                return;
            }
            throw error;
        }
        future.thenAccept(webParserResponse -> {
            if (!isAdded()) return;
            getActivity().runOnUiThread(() -> {
                if (!isAdded() || !chapterHandoff.isCurrentLoad(loadGeneration, url)) return;
                boolean chapterHasContent = hasChapterContent(webParserResponse);
                if (replayCopySession && !chapterHasContent) {
                    loadingLayout.setVisibility(View.GONE);
                    fullTextEditText.setVisibility(View.VISIBLE);
                    fullTextEditText.setText("No content found for this URL. Please check the URL or try a different chapter.");
                    launchTtsAfterLoad = false;
                    return;
                }
                if (restorationFallback != null && !hasChapterContent(webParserResponse)) {
                    restoreReaderSnapshot(restorationFallback);
                    return;
                }
                // Hide loading spinner and show text
                loadingLayout.setVisibility(View.GONE);
                fullTextEditText.setVisibility(View.VISIBLE);

                currentLink = url;

                TtsOfflineQueue.TtsUiState newState =
                        TtsJobClient.getInstance(requireContext())
                                .getOfflineQueue().getState(currentLink);
                updateTtsStatusDisplay(newState);

                nextLink = webParserResponse.next;
                if (nextLink != null && !nextLink.toString().isEmpty()) {
                    JeanniusLogger.log("Jeannius next link not empty: " + nextLink);
                } else {
                    JeanniusLogger.log("jeannius!!! next link is empty");
                }

                previousLink = webParserResponse.prev;
                if (previousLink != null && !previousLink.toString().isEmpty()) {
                    JeanniusLogger.log("Jeannius previous link not empty: " + previousLink);
                } else {
                    JeanniusLogger.log("jeannius!!! previous link is empty");
                }

                titleAndHost = webParserResponse.getTitleAndHost();
                if (titleAndHost != null && !titleAndHost.isEmpty()) {
                    JeanniusLogger.log("Jeannius title not empty: " + titleAndHost);
                    JeanniusLogger.log("Jeannius saving: " + currentLink);
                } else {
                    JeanniusLogger.log("jeannius!!! title is empty - skipping DB save until title available");
                }

                chapterHandoff.setNextChapter(loadGeneration, url, nextLink);
                if (nextLink != null && !nextLink.isEmpty()) {
                    ensurePrefetcher();
                    prefetcher.prefetch(url, nextLink, titleAndHost,
                            freeNovelSynonyms, blockedStringsSet,
                            readerSession.getReplayCopyId(),
                            candidate -> offerPrefetchedCandidate(loadGeneration, candidate));
                }

                if (readerSession.shouldSaveCanonicalPosition()
                        && readingPositionRepository != null) {
                    readingPositionRepository.saveReadingPosition(currentLink, titleAndHost,
                            previousLink, nextLink, getActivity());
                } else if (readerSession.shouldSaveCopyPosition(chapterHasContent)) {
                    String chapterLabel = ChapterLabelExtractor
                            .extractChapterFromTitle(titleAndHost);
                    databaseHelper.saveReplayCopyPosition(replayCopyId, currentLink,
                            chapterLabel, System.currentTimeMillis(), previousLink, nextLink);
                    currentNovel = databaseHelper.getReplayCopyById(replayCopyId);
                }

                loadNotesForCurrentNovel(currentLink);

                tempText = webParserResponse.text;
                if (tempText != null && tempText.length() > 0) {
                    captureDisplayedNovelIdentity();
                    fullTextEditText.setText(tempText.toString());
                    // Cache rendered content for state restoration
                    if (getContext() != null) {
                        saveLocally(tempText.toString(), readerContentCacheName(), getContext());
                    }
                    if (launchTtsAfterLoad) {
                        launchTtsAfterLoad = false;
                        initiateTtsProviderFlow();
                    }
                } else {
                    displayedNovelId = 0L;
                    displayedChapterLastReadDate = 0L;
                    launchTtsAfterLoad = false;
                    fullTextEditText.setText("No content found for this URL. Please check the URL or try a different chapter.");
                }
            });

        }).exceptionally(ex -> {
            if (!isAdded()) return null;
            getActivity().runOnUiThread(() -> {
                if (!isAdded() || !chapterHandoff.isCurrentLoad(loadGeneration, url)) return;
                launchTtsAfterLoad = false;

                if (restorationFallback != null) {
                    restoreReaderSnapshot(restorationFallback);
                    JeanniusLogger.log("ReaderFragment: Saved-position open failed; restored cached chapter");
                    return;
                }

                loadingLayout.setVisibility(View.GONE);
                fullTextEditText.setVisibility(View.VISIBLE);
                fullTextEditText.setText("Error loading content: " + ex.getMessage());
                toastUser(ex.getMessage());
            });
            return null;
        });
    }

    private boolean hasChapterContent(@Nullable WebParserResponse response) {
        return response != null && response.text != null && response.text.length() > 0;
    }

    private void captureDisplayedNovelIdentity() {
        if (currentNovel == null || currentNovel.getId() <= 0
                || currentNovel.getLastReadDate() <= 0
                || !currentLink.equals(currentNovel.getUrl())) {
            displayedNovelId = 0L;
            displayedChapterLastReadDate = 0L;
            return;
        }
        displayedNovelId = currentNovel.getId();
        displayedChapterLastReadDate = currentNovel.getLastReadDate();
    }
    
    private void initiateTtsProviderFlow() {
        JeanniusLogger.log("ReaderTTS", "initiateTtsProviderFlow called, tempText=" + (tempText == null ? "null" : tempText.length()));
        if (tempText == null || tempText.length() == 0) {
            toastUser("Please wait for content to load, then try again");
            return;
        }
        TtsProviderManager.ProviderCallback callback = new TtsProviderManager.ProviderCallback() {
            @Override
            public void onS1MiniSelected() {
                invalidateServicePrefetchForProviderSelection();
                long requestId = beginInAppPlaybackRequest();
                if (requestId == 0L) return;
                runAfterPreparationAccepted(requestId,
                        () -> startInAppPlaybackWork(requestId));
            }

            @Override
            public void onVoiceAloudSelected() {
                invalidateServicePrefetchForProviderSelection();
                launchTtsApp();
            }
        };
        ttsProviderManager.resolveProvider(requireContext(), callback);
    }

    private long beginInAppPlaybackRequest() {
        if (!isAdded() || tempText == null || tempText.length() == 0) return 0L;

        if (currentPlaybackRequestId != 0L) {
            failPlaybackRequest(currentPlaybackRequestId, null);
        }
        cancelCachedPlayCheck();
        deferredPreparationRequestId = 0L;
        deferredPreparationWork = null;
        pendingPlaybackChapterUrl = null;
        pendingPlaybackCacheKey = null;
        pendingPlaybackRequestId = 0L;
        if (!requestPlaybackServiceBinding()) {
            toastUser("Unable to connect to playback");
            return 0L;
        }

        long requestId = PLAYBACK_REQUEST_SEQUENCE.incrementAndGet();
        boolean activePlayback = playbackService != null
                && playbackService.getPlaybackState() != TtsPlaybackState.STOPPED;
        PlaybackServiceLifecycle.ProviderDecision decision =
                PlaybackServiceLifecycle.onProviderSelected(true, activePlayback);
        if (decision == PlaybackServiceLifecycle.ProviderDecision.IGNORE_EXTERNAL_PROVIDER) {
            return 0L;
        }

        currentPlaybackRequestId = requestId;
        Intent prepareIntent = new Intent(requireContext(), TtsPlaybackService.class)
                .setAction(TtsPlaybackService.ACTION_PREPARE_PLAYBACK)
                .putExtra(TtsPlaybackService.EXTRA_PREPARATION_ID, requestId);
        try {
            // This call is made directly from the provider-selection callback, before
            // cache validation or any network work can outlive the visible activity.
            ContextCompat.startForegroundService(requireContext(), prepareIntent);
        } catch (RuntimeException error) {
            currentPlaybackRequestId = 0L;
            JeanniusLogger.log("ReaderTTS", "Playback service start refused; pending Play dropped: "
                    + error.getClass().getSimpleName());
            toastUser("Unable to start playback. Return to the reader and press Play again.");
            return 0L;
        }

        if (serviceBound && playbackService != null) {
            if (!playbackService.beginPlaybackPreparation(requestId)) {
                currentPlaybackRequestId = 0L;
                toastUser("Unable to prepare playback");
                return 0L;
            }
        }
        return requestId;
    }

    private boolean requestPlaybackServiceBinding() {
        if (serviceBound || serviceBindRequested) return true;
        if (!isAdded()) return false;
        Intent serviceIntent = new Intent(requireContext(), TtsPlaybackService.class);
        Context bindingContext = requireContext().getApplicationContext();
        serviceBindRequested = bindingContext.bindService(
                serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE);
        playbackServiceBindingContext = serviceBindRequested ? bindingContext : null;
        return serviceBindRequested;
    }

    private void unbindPlaybackService() {
        if (!serviceBindRequested) return;
        Context bindingContext = playbackServiceBindingContext;
        if (bindingContext != null) bindingContext.unbindService(serviceConnection);
        playbackServiceBindingContext = null;
        serviceBindRequested = false;
        serviceBound = false;
        playbackService = null;
    }

    private void runAfterPreparationAccepted(long requestId, Runnable work) {
        if (!isCurrentPlaybackRequest(requestId)) return;
        if (serviceBound && playbackService != null) {
            if (!playbackService.isPlaybackPreparationAccepted(requestId)
                    && !playbackService.beginPlaybackPreparation(requestId)) {
                failPlaybackRequest(requestId, "Unable to prepare playback");
                return;
            }
            work.run();
            return;
        }
        deferredPreparationRequestId = requestId;
        deferredPreparationWork = work;
    }

    private void runDeferredPreparationWork() {
        long requestId = deferredPreparationRequestId;
        Runnable work = deferredPreparationWork;
        deferredPreparationRequestId = 0L;
        deferredPreparationWork = null;
        if (requestId == 0L || work == null || !isCurrentPlaybackRequest(requestId)) return;
        if (playbackService == null
                || (!playbackService.isPlaybackPreparationAccepted(requestId)
                && !playbackService.beginPlaybackPreparation(requestId))) {
            failPlaybackRequest(requestId, "Unable to prepare playback");
            return;
        }
        work.run();
    }

    private void startInAppPlaybackWork(long requestId) {
        if (!isAdded() || !isCurrentPlaybackRequest(requestId)
                || tempText == null || tempText.length() == 0) {
            failPlaybackRequest(requestId, "The selected chapter is no longer available");
            return;
        }

        JeanniusLogger.log("ReaderTTS", "onS1MiniSelected, checking cache first");
        TtsJobClient client = TtsJobClient.getInstance(requireContext());
        String chapterUrl = currentLink;
        String text = tempText.toString();
        String cacheKey = TtsJobClient.buildIdempotencyKey(
                chapterUrl, text, TtsJobClient.VOICE);
        AudioCacheManager cacheManager = client.getAudioCacheManager();

        AudioCacheManager.CacheSnapshot cachedSnapshot;
        try {
            cachedSnapshot = cacheManager.snapshot(cacheKey);
        } catch (RuntimeException error) {
            failPlaybackRequest(requestId, "Unable to check cached audio");
            return;
        }
        if (cachedSnapshot != null) {
            try {
                startCachedPlayRevalidation(
                        client, cachedSnapshot, chapterUrl, cacheKey, requestId);
            } catch (RuntimeException error) {
                failPlaybackRequest(requestId, "Unable to check cached audio");
            }
            return;
        }

        loadingLayout.setVisibility(View.GONE);
        CompletableFuture<File> download;
        try {
            download = client.fetchPrerenderedAudio(text, chapterUrl);
        } catch (RuntimeException error) {
            failPlaybackRequest(requestId, "Unable to prepare cached audio");
            return;
        }
        playbackDownloadFuture = download;
        download.thenAcceptAsync(file -> {
            if (playbackDownloadFuture == download) playbackDownloadFuture = null;
            if (!isAdded() || !isCurrentPlaybackRequest(requestId)) return;
            String readyKey = TtsJobClient.buildIdempotencyKey(
                    chapterUrl, text, TtsJobClient.VOICE);
            playOrDeferUntilServiceBound(chapterUrl, readyKey, requestId);
        }, ContextCompat.getMainExecutor(requireContext())).exceptionally(ex -> {
            if (playbackDownloadFuture == download) playbackDownloadFuture = null;
            if (!isAdded() || !isCurrentPlaybackRequest(requestId)) return null;
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            requireActivity().runOnUiThread(() -> {
                if (!isAdded() || !isCurrentPlaybackRequest(requestId)) return;
                failPlaybackRequest(requestId, null);
                if (cause instanceof CancellationException) {
                    return;
                } else if (cause instanceof TtsJobClient.TtsNotReadyException) {
                    loadingLayout.setVisibility(View.GONE);
                    toastUser("not ready yet");
                } else {
                    ttsProviderManager.suggestFallback(requireContext(),
                            cause.getMessage(),
                            new TtsProviderManager.ProviderCallback() {
                                @Override public void onS1MiniSelected() {}
                                @Override public void onVoiceAloudSelected() { launchTtsApp(); }
                            });
                }
            });
            return null;
        });
    }

    private void startCachedPlayRevalidation(TtsJobClient client,
                                             AudioCacheManager.CacheSnapshot snapshot,
                                             String chapterUrl, String cacheKey,
                                             long requestId) {
        CachedPlaybackCoordinator.Request request =
                cachedPlaybackCoordinator.begin(chapterUrl, cacheKey);
        loadingText.setText("Checking cached audio...");
        loadingLayout.setVisibility(View.VISIBLE);
        Executor mainExecutor = androidx.core.content.ContextCompat
                .getMainExecutor(requireContext());
        TtsJobClient.CachedReplacementGate replacementGate = (key, stillActive) -> {
            CompletableFuture<Void> released = new CompletableFuture<>();
            mainExecutor.execute(() -> {
                if (stillActive.getAsBoolean() && cachedPlaybackCoordinator.isCurrent(request)
                        && isAdded() && serviceBound && playbackService != null) {
                    playbackService.releaseLoadedAudioForReplacement(key);
                }
                released.complete(null);
            });
            return released;
        };
        CompletableFuture<File> future = client.revalidateCachedAudio(
                chapterUrl, snapshot, true, replacementGate);
        cachedPlayFuture = future;
        future.whenCompleteAsync((file, error) -> {
            if (!isAdded() || !isCurrentPlaybackRequest(requestId)
                    || !cachedPlaybackCoordinator.isCurrent(request)) return;
            if (!cachedPlaybackCoordinator.finish(request)) return;
            cachedPlayFuture = null;
            loadingLayout.setVisibility(View.GONE);
            if (error == null && file != null) {
                CachedPlaybackCoordinator.installFromStart(file,
                        (selectedFile, startPositionMs) ->
                                playOrDeferUntilServiceBound(
                                        chapterUrl, cacheKey, requestId));
                return;
            }
            Throwable cause = error != null && error.getCause() != null
                    ? error.getCause() : error;
            failPlaybackRequest(requestId, null);
            if (cause instanceof CancellationException) return;
            if (cause instanceof TtsJobClient.TtsNotReadyException) {
                toastUser("not ready yet");
            } else if (cause != null) {
                ttsProviderManager.suggestFallback(requireContext(), cause.getMessage(),
                        new TtsProviderManager.ProviderCallback() {
                            @Override public void onS1MiniSelected() {}
                            @Override public void onVoiceAloudSelected() { launchTtsApp(); }
                        });
            }
        }, mainExecutor);
    }

    private void cancelCachedPlayCheck() {
        cancelPlaybackDownload();
        boolean ownsCheckingIndicator = cachedPlaybackCoordinator.invalidate();
        CompletableFuture<File> future = cachedPlayFuture;
        cachedPlayFuture = null;
        if (future != null) future.cancel(true);
        if (ownsCheckingIndicator && loadingLayout != null) {
            loadingLayout.setVisibility(View.GONE);
        }
    }

    private void cancelPlaybackDownload() {
        CompletableFuture<File> future = playbackDownloadFuture;
        playbackDownloadFuture = null;
        if (future != null) future.cancel(true);
    }

    private void updateTtsStatusDisplay(TtsOfflineQueue.TtsUiState state) {
        if (!isAdded()) return;
        switch (state) {
            case GENERATING:
                loadingText.setText("Generating audio...");
                loadingLayout.setVisibility(View.VISIBLE);
                break;
            case READY:
                loadingLayout.setVisibility(View.GONE);
                toastUser("TTS audio ready");
                break;
            case OFFLINE_READY:
                loadingLayout.setVisibility(View.GONE);
                toastUser("Cached audio available");
                break;
            case ERROR:
                loadingLayout.setVisibility(View.GONE);
                toastUser("TTS job failed");
                break;
            case IDLE:
            default:
                loadingLayout.setVisibility(View.GONE);
                break;
        }
    }

    private void launchTtsApp() {
        if (tempText == null || tempText.length() == 0) {
            toastUser("Please wait for content to load, then try again");
            return;
        }
        
        Intent callIntent = new Intent();
        callIntent.setPackage("com.hyperionics.avar");
        callIntent.setAction(Intent.ACTION_SEND);
        callIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT);
        callIntent.putExtra(Intent.EXTRA_TEXT, tempText.toString());
        callIntent.setType("text/plain");
        
        try {
            startForResult.launch(callIntent, ActivityOptionsCompat.makeTaskLaunchBehind());
        } catch (ActivityNotFoundException e) {
            toastUser(e.getMessage());
        }
    }
    
    private void toastUser(String message) {
        Toast.makeText(getContext(), message, Toast.LENGTH_SHORT).show();
    }
    
    private void executeNext() {
        cancelCachedPlayCheck();
        pendingPlaybackChapterUrl = null;
        pendingPlaybackCacheKey = null;
        if (nextLink == null || nextLink.length() == 0) {
            toastUser("No next link");
        } else {
            clearCandidateBeforeExplicitNavigation();
            if (serviceBound && playbackService != null
                    && playbackService.getPlaybackState() != TtsPlaybackState.STOPPED) {
                playbackService.stop();
            }
            urlEditText.setText(nextLink);
            JeanniusLogger.log("nextLink", nextLink);
            loadNovelContent();
        }
    }

    private void executePrevious() {
        cancelCachedPlayCheck();
        pendingPlaybackChapterUrl = null;
        pendingPlaybackCacheKey = null;
        if (previousLink == null || previousLink.length() == 0) {
            toastUser("No previous link");
        } else {
            clearCandidateBeforeExplicitNavigation();
            if (serviceBound && playbackService != null
                    && playbackService.getPlaybackState() != TtsPlaybackState.STOPPED) {
                playbackService.stop();
            }
            urlEditText.setText(previousLink);
            JeanniusLogger.log("previousLink", previousLink);
            loadNovelContent();
        }
    }
    
    private boolean isValidURL(String url) {
        return ChapterUrlValidator.isValid(url);
    }
    
    static String extractNovelBaseUrl(String chapterUrl) {
        return com.jeannius.lightnovelreader.sync.NovelUrlExtractor.extractNovelBaseUrl(chapterUrl);
    }

    
    
    private void toggleNotesSection() {
        if (replayCopySession) return;
        if (personalNotesEditText.getVisibility() == View.GONE) {
            personalNotesEditText.setVisibility(View.VISIBLE);
            saveNotesButton.setVisibility(View.VISIBLE);
            toggleNotesButton.setText("Hide Notes");
        } else {
            personalNotesEditText.setVisibility(View.GONE);
            saveNotesButton.setVisibility(View.GONE);
            toggleNotesButton.setText("Personal Notes");
        }
    }
    
    private void loadNotesForCurrentNovel(String url) {
        if (replayCopySession) {
            personalNotesEditText.setText("");
            configureCopyNotesUi();
            return;
        }
        // Try to find novel by title first, fall back to URL for migration
        Novel novel = null;
        if (titleAndHost != null && !titleAndHost.isEmpty()) {
            novel = databaseHelper.getNovelByTitle(titleAndHost);
        }
        if (novel == null) {
            novel = databaseHelper.getNovelByUrl(url);
        }
        if (novel != null) {
            currentNovel = novel;
            String notes = novel.getPersonalNotes();
            if (notes != null && !notes.isEmpty()) {
                personalNotesEditText.setText(notes);
            } else {
                personalNotesEditText.setText("");
            }
        }
    }
    
    private void savePersonalNotes() {
        if (replayCopySession) {
            personalNotesEditText.setText("");
            return;
        }
        if (currentNovel != null) {
            String notes = personalNotesEditText.getText().toString();
            databaseHelper.updatePersonalNotes(currentNovel.getTitle(), notes);
            currentNovel.setPersonalNotes(notes);
            Toast.makeText(getContext(), "Notes saved", Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(getContext(), "Please load a novel first", Toast.LENGTH_SHORT).show();
        }
    }
    
    private void setupPlaybackControls() {
        playPauseButton.setOnClickListener(v -> {
            if (!serviceBound || playbackService == null) return;
            TtsPlaybackState state = playbackService.getPlaybackState();
            if (state == TtsPlaybackState.PLAYING) {
                playbackService.pause();
            } else if (state == TtsPlaybackState.PAUSED) {
                playbackService.resume();
            }
        });
        skipBackwardButton.setOnClickListener(v -> {
            if (serviceBound && playbackService != null) {
                playbackService.skipBackwardThirtySeconds();
            }
        });
        skipForwardButton.setOnClickListener(v -> {
            if (serviceBound && playbackService != null) {
                playbackService.skipForwardThirtySeconds();
            }
        });
        speedButton.setOnClickListener(v -> {
            float initial;
            if (pendingPickerSpeed != null) {
                initial = pendingPickerSpeed;
            } else if (playbackService != null) {
                initial = playbackService.getSpeed();
            } else {
                initial = TtsPlaybackService.DEFAULT_SPEED;
            }
            SpeedPickerDialogFragment.newInstance(initial)
                    .show(getParentFragmentManager(), "speed_picker");
        });
        getParentFragmentManager().setFragmentResultListener(
                SpeedPickerDialogFragment.RESULT_KEY, getViewLifecycleOwner(),
                (key, bundle) -> {
                    float speed = bundle.getFloat(SpeedPickerDialogFragment.RESULT_SPEED);
                    speedButton.setText(TtsPlaybackService.formatSpeed(speed));
                    if (playbackService != null) {
                        playbackService.setSpeed(speed);
                        pendingPickerSpeed = null;
                    } else {
                        pendingPickerSpeed = speed;
                    }
                });
        sleepButton.setOnClickListener(v -> {
            if (!serviceBound || playbackService == null) return;
            PopupMenu popup = new PopupMenu(requireContext(), v);
            popup.getMenu().add(0, 1, 0, "15 minutes");
            popup.getMenu().add(0, 2, 1, "30 minutes");
            popup.getMenu().add(0, 3, 2, "45 minutes");
            popup.getMenu().add(0, 4, 3, "60 minutes");
            popup.getMenu().add(0, 5, 4, "End of chapter");
            popup.getMenu().add(0, 6, 5, "Off");
            popup.setOnMenuItemClickListener(item -> {
                switch (item.getItemId()) {
                    case 1: playbackService.setSleepTimer(15 * 60 * 1000L); break;
                    case 2: playbackService.setSleepTimer(30 * 60 * 1000L); break;
                    case 3: playbackService.setSleepTimer(45 * 60 * 1000L); break;
                    case 4: playbackService.setSleepTimer(60 * 60 * 1000L); break;
                    case 5: playbackService.setSleepTimerEndOfChapter(); break;
                    case 6: playbackService.setSleepTimer(0); break;
                }
                return true;
            });
            popup.show();
        });
    }

    private void updatePlaybackUI(TtsPlaybackState state, String chapterUrl) {
        if (!isAdded()) return;
        switch (state) {
            case PLAYING:
                playbackControlBar.setVisibility(View.VISIBLE);
                playPauseButton.setImageResource(android.R.drawable.ic_media_pause);
                playPauseButton.setEnabled(true);
                playbackProgress.setIndeterminate(false);
                playbackProgress.setVisibility(View.VISIBLE);
                awaitingText.setVisibility(View.GONE);
                break;
            case PAUSED:
                playbackControlBar.setVisibility(View.VISIBLE);
                playPauseButton.setImageResource(android.R.drawable.ic_media_play);
                playPauseButton.setEnabled(true);
                playbackProgress.setIndeterminate(false);
                playbackProgress.setVisibility(View.VISIBLE);
                awaitingText.setVisibility(View.GONE);
                if (serviceBound && playbackService != null) {
                    updateProgressUI(playbackService.getPositionMs(), playbackService.getDurationMs());
                }
                break;
            case BUFFERING:
                playbackControlBar.setVisibility(View.VISIBLE);
                playPauseButton.setEnabled(false);
                playbackProgress.setIndeterminate(true);
                playbackProgress.setVisibility(View.VISIBLE);
                awaitingText.setVisibility(View.GONE);
                playbackTimeText.setText("0:00 / --:--");
                break;
            case STOPPED:
                playbackControlBar.setVisibility(View.GONE);
                break;
        }
    }

    private void updateProgressUI(long positionMs, long durationMs) {
        if (!isAdded()) return;
        if (durationMs > 0) {
            playbackProgress.setMax((int) durationMs);
            playbackProgress.setProgress((int) positionMs);
        }
        playbackTimeText.setText(formatTime(positionMs, durationMs));
    }

    private String formatTime(long positionMs, long durationMs) {
        if (durationMs <= 0) return "0:00 / --:--";
        long posSec = positionMs / 1000;
        long durSec = durationMs / 1000;
        boolean hourFormat = durSec >= 3600;
        return formatTimePart(posSec, hourFormat) + " / " + formatTimePart(durSec, hourFormat);
    }

    private String formatTimePart(long totalSeconds, boolean hourFormat) {
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;
        if (hourFormat) {
            return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
        } else {
            return String.format(Locale.US, "%d:%02d", minutes, seconds);
        }
    }

    private void restorePlaybackUI() {
        if (!serviceBound || playbackService == null || !isAdded()) return;
        TtsPlaybackState state = playbackService.getPlaybackState();
        speedButton.setText(TtsPlaybackService.formatSpeed(playbackService.getSpeed()));
        updatePlaybackUI(state, playbackService.getCurrentChapterUrl());
    }


    private void checkNotificationPermissionAndPlay(String chapterUrl, String cacheKey,
                                                    long requestId) {
        if (!isAdded() || !isCurrentPlaybackRequest(requestId)) return;
        if (!serviceBound || playbackService == null
                || !playbackService.isPlaybackPreparationAccepted(requestId)) {
            failPlaybackRequest(requestId, "Unable to prepare playback");
            return;
        }
        SharedPreferences prefs = requireContext().getSharedPreferences("tts_config", Context.MODE_PRIVATE);
        boolean promptShown = prefs.getBoolean("tts_notification_prompt_shown", false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !promptShown) {
            if (!NotificationManagerCompat.from(requireContext()).areNotificationsEnabled()) {
                prefs.edit().putBoolean("tts_notification_prompt_shown", true).apply();
                toastUser("Enable notifications for lock-screen playback controls");
            }
        }
        playbackService.setChapterInfo(
                titleAndHost != null && !titleAndHost.isEmpty() ? titleAndHost : "Light Novel Reader",
                currentLink != null ? currentLink : "Playing");
        if (!playbackService.play(chapterUrl, cacheKey, requestId)) {
            failPlaybackRequest(requestId, "Unable to start playback");
            return;
        }
        currentPlaybackRequestId = 0L;
        clearPendingPlayback(requestId);
    }

    private void checkNotificationPermissionAndPlay(String chapterUrl, String cacheKey) {
        long requestId = pendingPlaybackRequestId;
        pendingPlaybackRequestId = 0L;
        checkNotificationPermissionAndPlay(chapterUrl, cacheKey, requestId);
    }

    private void playOrDeferUntilServiceBound(String chapterUrl, String cacheKey,
                                              long requestId) {
        if (!isCurrentPlaybackRequest(requestId)) return;
        if (serviceBound && playbackService != null) {
            checkNotificationPermissionAndPlay(chapterUrl, cacheKey, requestId);
            return;
        }
        pendingPlaybackChapterUrl = chapterUrl;
        pendingPlaybackCacheKey = cacheKey;
        pendingPlaybackRequestId = requestId;
    }

    private void playPendingAudioWhenServiceConnected() {
        if (pendingPlaybackChapterUrl == null || pendingPlaybackCacheKey == null
                || pendingPlaybackRequestId == 0L) return;
        String chapterUrl = pendingPlaybackChapterUrl;
        String cacheKey = pendingPlaybackCacheKey;
        pendingPlaybackChapterUrl = null;
        pendingPlaybackCacheKey = null;
        checkNotificationPermissionAndPlay(chapterUrl, cacheKey);
    }

    private boolean isCurrentPlaybackRequest(long requestId) {
        return PlaybackServiceLifecycle.isCurrentRequest(
                currentPlaybackRequestId, requestId);
    }

    private void clearPendingPlayback(long requestId) {
        if (pendingPlaybackRequestId != requestId) return;
        pendingPlaybackChapterUrl = null;
        pendingPlaybackCacheKey = null;
        pendingPlaybackRequestId = 0L;
    }

    private void failPlaybackRequest(long requestId, String message) {
        if (!isCurrentPlaybackRequest(requestId)) return;
        cancelPlaybackDownload();
        if (serviceBound && playbackService != null) {
            playbackService.cancelPlaybackPreparation(requestId);
        } else if (getContext() != null) {
            Intent cancelIntent = new Intent(requireContext(), TtsPlaybackService.class)
                    .setAction(TtsPlaybackService.ACTION_CANCEL_PREPARATION)
                    .putExtra(TtsPlaybackService.EXTRA_PREPARATION_ID, requestId);
            try {
                ComponentName cancellationStart = requireContext().startService(cancelIntent);
                if (cancellationStart == null) {
                    retainPreparationCancellationUntilBound(requestId,
                            "service did not accept cancellation");
                }
            } catch (RuntimeException error) {
                retainPreparationCancellationUntilBound(requestId,
                        error.getClass().getSimpleName());
            }
        } else {
            retainPreparationCancellationUntilBound(requestId, "reader context unavailable");
        }
        currentPlaybackRequestId = 0L;
        if (deferredPreparationRequestId == requestId) {
            deferredPreparationRequestId = 0L;
            deferredPreparationWork = null;
        }
        clearPendingPlayback(requestId);
        if (message != null && isAdded()) toastUser(message);
    }

    private void retainPreparationCancellationUntilBound(long requestId, String reason) {
        pendingPreparationCancellationId = Math.max(
                pendingPreparationCancellationId, requestId);
        JeanniusLogger.log("ReaderTTS", "Playback preparation cancellation retained: " + reason);
    }


    @Override
    public void onResume() {
        super.onResume();
        if (playbackService != null && speedButton != null) {
            speedButton.setText(TtsPlaybackService.formatSpeed(playbackService.getSpeed()));
        }
    }

    @Override
    public void onDestroyView() {
        playbackViewDestroyed = true;
        handOffManualPlaybackPrefetchSource();
        cancelCachedPlayCheck();
        chapterHandoff.invalidate();
        if (currentPlaybackRequestId != 0L) {
            failPlaybackRequest(currentPlaybackRequestId, null);
        }
        pendingPlaybackChapterUrl = null;
        pendingPlaybackCacheKey = null;
        pendingPlaybackRequestId = 0L;
        if (prefetcher != null) {
            prefetcher.shutdown();
            prefetcher = null;
        }
        if (serviceBound && playbackService != null && playbackStateListener != null) {
            playbackService.removePlaybackStateListener(playbackStateListener);
            playbackStateListener = null;
        }
        if (serviceBindRequested && pendingPreparationCancellationId == 0L) {
            unbindPlaybackService();
        }
        TtsJobClient client = TtsJobClient.getInstance(requireContext());
        if (stateListener != null) {
            client.getOfflineQueue().removeStateListener(stateListener);
            stateListener = null;
        }
        if (offlineQueueLease != null) {
            offlineQueueLease.release();
            offlineQueueLease = null;
        }
        super.onDestroyView();
    }

    private void handOffManualPlaybackPrefetchSource() {
        if (!serviceBound || playbackService == null || currentLink == null
                || nextLink == null || nextLink.isEmpty()) return;
        try {
            playbackService.setManualPlaybackPrefetchSource(
                    currentLink, nextLink, readerSession.getReplayCopyId());
        } catch (RuntimeException error) {
            JeanniusLogger.log("ReaderFragment: Unable to hand off chapter prefetch source: "
                    + error.getClass().getSimpleName());
        }
    }

    @Override
    public void onDestroy() {
        if (t1 != null) {
            t1.stop();
            t1.shutdown();
        }
        super.onDestroy();
    }
}
