package com.jeannius.lightnovelreader;

import android.os.Bundle;
import android.view.MenuItem;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.core.splashscreen.SplashScreen;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentTransaction;

import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.jeannius.lightnovelreader.databinding.ActivityMainWithBottomNavBinding;
import com.jeannius.lightnovelreader.fragments.LibraryFragment;
import com.jeannius.lightnovelreader.fragments.ParsersFragment;
import com.jeannius.lightnovelreader.fragments.ReaderFragment;
import com.jeannius.lightnovelreader.fragments.SettingsFragment;
import com.jeannius.lightnovelreader.sync.ReadingListBootstrapSync;

public class MainActivityWithBottomNav extends AppCompatActivity {
    
    private ActivityMainWithBottomNavBinding binding;
    private BottomNavigationView bottomNavigationView;
    private boolean isNavigatingProgrammatically = false;
    
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        SplashScreen.installSplashScreen(this);
        super.onCreate(savedInstanceState);

        binding = ActivityMainWithBottomNavBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        
        Toolbar toolbar = binding.toolbar;
        setSupportActionBar(toolbar);
        
        bottomNavigationView = binding.bottomNavigation;
        bottomNavigationView.setOnItemSelectedListener(item -> handleNavigationItemSelected(item));
        
        // Set default fragment
        if (savedInstanceState == null) {
            loadFragment(new ReaderFragment());
        }

        ReadingListBootstrapSync.run(getApplicationContext());
    }
    
    private boolean handleNavigationItemSelected(@NonNull MenuItem item) {
        // Skip handling if we're navigating programmatically to avoid double fragment creation
        if (isNavigatingProgrammatically) {
            isNavigatingProgrammatically = false;
            return true;
        }
        
        Fragment fragment = null;
        
        int itemId = item.getItemId();
        if (itemId == R.id.navigation_reader) {
            fragment = new ReaderFragment();
        } else if (itemId == R.id.navigation_library) {
            fragment = new LibraryFragment();
        } else if (itemId == R.id.navigation_parsers) {
            fragment = new ParsersFragment();
        } else if (itemId == R.id.navigation_settings) {
            fragment = new SettingsFragment();
        }
        
        if (fragment != null) {
            loadFragment(fragment);
            return true;
        }
        
        return false;
    }
    
    private void loadFragment(Fragment fragment) {
        getSupportFragmentManager().popBackStackImmediate(null, androidx.fragment.app.FragmentManager.POP_BACK_STACK_INCLUSIVE);
        FragmentTransaction transaction = getSupportFragmentManager().beginTransaction();
        transaction.replace(R.id.fragment_container, fragment);
        transaction.commit();
    }
    
    public void navigateToReader() {
        bottomNavigationView.setSelectedItemId(R.id.navigation_reader);
    }
    
    public void navigateToReaderWithUrl(String url) {
        ReaderFragment readerFragment = new ReaderFragment();
        Bundle args = new Bundle();
        args.putString("url", url);
        readerFragment.setArguments(args);

        // Library→reader is in-section navigation: preserve back stack
        FragmentTransaction transaction = getSupportFragmentManager().beginTransaction();
        transaction.replace(R.id.fragment_container, readerFragment);
        transaction.addToBackStack(null);
        transaction.commit();

        isNavigatingProgrammatically = true;
        bottomNavigationView.setSelectedItemId(R.id.navigation_reader);
    }

    public void navigateToReplayCopy(long replayCopyId) {
        ReaderFragment readerFragment = new ReaderFragment();
        Bundle args = new Bundle();
        args.putLong("replay_copy_id", replayCopyId);
        readerFragment.setArguments(args);

        FragmentTransaction transaction = getSupportFragmentManager().beginTransaction();
        transaction.replace(R.id.fragment_container, readerFragment);
        transaction.addToBackStack(null);
        transaction.commit();

        isNavigatingProgrammatically = true;
        bottomNavigationView.setSelectedItemId(R.id.navigation_reader);
    }
    
    public void navigateToSettings() {
        bottomNavigationView.setSelectedItemId(R.id.navigation_settings);
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        if (getSupportFragmentManager().getBackStackEntryCount() > 0) {
            getSupportFragmentManager().popBackStack();
            // After popping reader→library, reselect the Library tab
            isNavigatingProgrammatically = true;
            bottomNavigationView.setSelectedItemId(R.id.navigation_library);
        } else if (bottomNavigationView.getSelectedItemId() != R.id.navigation_reader) {
            isNavigatingProgrammatically = false;
            bottomNavigationView.setSelectedItemId(R.id.navigation_reader);
        } else {
            super.onBackPressed();
        }
    }
}
