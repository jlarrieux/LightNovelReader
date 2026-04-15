package com.jeannius.lightnovelreader.fragments;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.SeekBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.fragment.app.DialogFragment;

import com.jeannius.lightnovelreader.R;
import com.jeannius.lightnovelreader.tts.TtsPlaybackService;

public class SpeedPickerDialogFragment extends DialogFragment {

    public static final String ARG_INITIAL_SPEED = "initial_speed";
    public static final String STATE_PROGRESS = "progress";
    public static final String RESULT_KEY = "speed_picker_result";
    public static final String RESULT_SPEED = "speed";

    public static SpeedPickerDialogFragment newInstance(float initialSpeed) {
        SpeedPickerDialogFragment f = new SpeedPickerDialogFragment();
        Bundle args = new Bundle();
        args.putFloat(ARG_INITIAL_SPEED, initialSpeed);
        f.setArguments(args);
        return f;
    }

    @VisibleForTesting
    static int toProgress(float speed) {
        float clamped = Math.max(TtsPlaybackService.MIN_SPEED,
                Math.min(TtsPlaybackService.MAX_SPEED, speed));
        int p = Math.round((clamped - TtsPlaybackService.MIN_SPEED) / TtsPlaybackService.SPEED_STEP);
        return Math.max(0, Math.min(50, p));
    }

    private SeekBar seekBar;
    private TextView preview;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.dialog_playback_speed, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        preview = view.findViewById(R.id.speed_preview);
        seekBar = view.findViewById(R.id.speed_seekbar);
        Button resetBtn = view.findViewById(R.id.speed_reset);
        Button cancelBtn = view.findViewById(R.id.speed_cancel);
        Button doneBtn = view.findViewById(R.id.speed_done);

        int initialProgress;
        if (savedInstanceState != null && savedInstanceState.containsKey(STATE_PROGRESS)) {
            initialProgress = savedInstanceState.getInt(STATE_PROGRESS);
        } else {
            Bundle args = getArguments();
            float initialSpeed = (args != null && args.containsKey(ARG_INITIAL_SPEED))
                    ? args.getFloat(ARG_INITIAL_SPEED)
                    : TtsPlaybackService.DEFAULT_SPEED;
            initialProgress = toProgress(initialSpeed);
        }
        seekBar.setProgress(initialProgress);
        preview.setText(TtsPlaybackService.formatSpeed(progressToSpeed(initialProgress)));

        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                preview.setText(TtsPlaybackService.formatSpeed(progressToSpeed(progress)));
            }

            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });

        resetBtn.setOnClickListener(v -> seekBar.setProgress(10));
        cancelBtn.setOnClickListener(v -> dismiss());
        doneBtn.setOnClickListener(v -> {
            float speed = progressToSpeed(seekBar.getProgress());
            Bundle result = new Bundle();
            result.putFloat(RESULT_SPEED, speed);
            getParentFragmentManager().setFragmentResult(RESULT_KEY, result);
            dismiss();
        });
    }

    private static float progressToSpeed(int progress) {
        return TtsPlaybackService.MIN_SPEED + progress * TtsPlaybackService.SPEED_STEP;
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (seekBar != null) {
            outState.putInt(STATE_PROGRESS, seekBar.getProgress());
        }
    }
}
