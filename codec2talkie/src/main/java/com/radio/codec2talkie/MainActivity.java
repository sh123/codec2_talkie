package com.radio.codec2talkie;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.view.MenuCompat;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;
import androidx.preference.PreferenceManager;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Typeface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.util.Log;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.fragment.app.Fragment;

import com.radio.codec2talkie.app.AppMessage;
import com.radio.codec2talkie.app.AppService;
import com.radio.codec2talkie.app.AppWorker;
import com.radio.codec2talkie.audio.CallFragment;
import com.radio.codec2talkie.connect.BleConnectActivity;
import com.radio.codec2talkie.connect.BluetoothConnectActivity;
import com.radio.codec2talkie.connect.BluetoothSocketHandler;
import com.radio.codec2talkie.connect.TcpIpConnectActivity;
import com.radio.codec2talkie.maps.MapFragment;
import com.radio.codec2talkie.settings.SettingsWrapper;
import com.radio.codec2talkie.storage.log.LogItemFragment;
import com.radio.codec2talkie.protocol.ProtocolFactory;
import com.radio.codec2talkie.recorder.RecorderActivity;
import com.radio.codec2talkie.settings.PreferenceKeys;
import com.radio.codec2talkie.settings.SettingsActivity;
import com.radio.codec2talkie.storage.message.group.MessageGroupFragment;
import com.radio.codec2talkie.tools.AudioTools;
import com.radio.codec2talkie.tools.DeviceIdTools;
import com.radio.codec2talkie.tools.PermissionsManager;
import com.radio.codec2talkie.tools.RadioTools;
import com.radio.codec2talkie.transport.TransportFactory;
import com.radio.codec2talkie.connect.UsbConnectActivity;
import com.radio.codec2talkie.connect.UsbPortHandler;
import com.radio.codec2talkie.ui.BaseActivity;
import com.radio.codec2talkie.ui.FragmentMenuHandler;

import java.util.Locale;

public class MainActivity extends BaseActivity implements ServiceConnection {

    private static final String TAG = MainActivity.class.getSimpleName();

    // S9 level at -93 dBm as per VHF Managers Handbook
    private final static int S_METER_S0_VALUE_DB = -147;
    // from S0 up to S9+40
    private final static int S_METER_RANGE_DB = 100;

    private final static long BACK_EXIT_MS_DELAY = 2000;

    private static final String TAG_TAB_CALL = "tab_call";
    private static final String TAG_TAB_MESSAGES = "tab_messages";
    private static final String TAG_TAB_LOG = "tab_log";
    private static final String TAG_TAB_MAP = "tab_map";

    private AppService _appService;
    private boolean _isServiceBound = false;

    private SharedPreferences _sharedPreferences;

    private boolean _isTestMode;
    private boolean _isBleEnabled;

    // fragments
    private CallFragment _callFragment;
    private MessageGroupFragment _messageGroupFragment;
    private LogItemFragment _logItemFragment;
    private MapFragment _mapFragment;

    // views
    private TextView _textTitle;
    private TextView _textConnInfo;
    private TextView _textStatus;
    private TextView _textTelemetry;
    private TextView _textCodecMode;
    private TextView _textRssi;
    private ProgressBar _progressAudioLevel;
    private ProgressBar _progressRssi;

    public static boolean isPaused = false;
    private boolean _isConnecting = false;
    private boolean _isAppExit = false;
    private boolean _isAppRestart = false;
    private boolean _isRigCtlUsbConnected = false;

    private long _backPressedTimestamp;

    @SuppressLint({"ClickableViewAccessibility", "SetTextI18n"})
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Log.i(TAG, "onCreate()");
        _sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this);

        // set theme
        String theme = _sharedPreferences.getString(PreferenceKeys.APP_THEME, "system");
        if (theme.equals("light"))
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
        else if (theme.equals("dark"))
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
        else
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);

        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // Hide default action bar
        if (getSupportActionBar() != null) {
            getSupportActionBar().hide();
        }

        // action bar button
        ImageButton buttonMenu = findViewById(R.id.btnMenu);
        buttonMenu.setOnClickListener(this::showMainPopupMenu);
        ImageButton buttonSettings = findViewById(R.id.btnSettings);
        buttonSettings.setOnClickListener(v -> {
            if (_appService != null && _appService.isTracking())
                _appService.stopTracking();
            startSettingsActivity();
        });
        ImageButton buttonTracking = findViewById(R.id.btnTracking);
        buttonTracking.setOnClickListener(this::showTrackingMenu);

        // states
        _isTestMode = SettingsWrapper.isLoopbackTransport(_sharedPreferences);
        _isBleEnabled = SettingsWrapper.isBleTransport(_sharedPreferences);
        _isAppRestart = false;
        _isAppExit = false;

        // status labels
        _textTitle = findViewById(R.id.textTitle);
        _textConnInfo = findViewById(R.id.textBtName);
        _textStatus = findViewById(R.id.textStatus);
        _textTelemetry = findViewById(R.id.textTelemetry);
        _textRssi = findViewById(R.id.textRssi);
        _textCodecMode = findViewById(R.id.codecMode);

        // title
        String appName = getResources().getString(R.string.app_name);
        String title = appName + " v" + BuildConfig.VERSION_NAME;
        setTitle(title);
        _textTitle.setText(title);

        // S-meter
        _progressRssi = findViewById(R.id.progressRssi);
        _progressRssi.setMax(S_METER_RANGE_DB);
        _progressRssi.getProgressDrawable().setColorFilter(
                new PorterDuffColorFilter(Color.GRAY, PorterDuff.Mode.SRC_IN));

        // show/hide S-meter
        FrameLayout frameRssi = findViewById(R.id.frameRssi);
        if (SettingsWrapper.isFreeDvSoundModemModulation(_sharedPreferences)) {
            frameRssi.setVisibility(View.VISIBLE);
        } else if (SettingsWrapper.isKissExtensionEnabled(_sharedPreferences) && !SettingsWrapper.isSoundModemEnabled(_sharedPreferences)) {
            int sLevelId = RadioTools.getMinimumDecodeSLevelLabel(_sharedPreferences, S_METER_S0_VALUE_DB);
            TextView sLevel = findViewById(sLevelId);
            if (sLevel != null) {
                sLevel.setTypeface(null, Typeface.BOLD_ITALIC);
            }
            frameRssi.setVisibility(View.VISIBLE);
        } else {
            frameRssi.setVisibility(View.GONE);
        }

        // UV bar
        int barMaxValue = AppWorker.getAudioMaxLevel() - AppWorker.getAudioMinLevel();
        _progressAudioLevel = findViewById(R.id.progressAudioLevel);
        _progressAudioLevel.setMax(barMaxValue);
        _progressAudioLevel.getProgressDrawable().setColorFilter(
                new PorterDuffColorFilter(AudioTools.colorFromAudioLevel(AppWorker.getAudioMinLevel()), PorterDuff.Mode.SRC_IN));

        // setup fragments
        if (savedInstanceState == null) {
            _callFragment = new CallFragment();
            _messageGroupFragment = new MessageGroupFragment();
            _logItemFragment = new LogItemFragment();
            _mapFragment = new MapFragment();
            FragmentManager fragmentManager = getSupportFragmentManager();
            _callFragment = (CallFragment) fragmentManager.findFragmentByTag(TAG_TAB_CALL);
            if (_callFragment == null)
                _callFragment = new CallFragment();
            loadMainFragment(_callFragment, false, TAG_TAB_CALL);
        } else {
            FragmentManager fragmentManager = getSupportFragmentManager();
            _callFragment = (CallFragment) fragmentManager.findFragmentByTag(TAG_TAB_CALL);
            _messageGroupFragment = (MessageGroupFragment) fragmentManager.findFragmentByTag(TAG_TAB_MESSAGES);
            _logItemFragment = (LogItemFragment) fragmentManager.findFragmentByTag(TAG_TAB_LOG);
            _mapFragment = (MapFragment) fragmentManager.findFragmentByTag(TAG_TAB_MAP);
            if (_callFragment == null)
                _callFragment = new CallFragment();
            if (_messageGroupFragment == null)
                _messageGroupFragment = new MessageGroupFragment();
            if (_logItemFragment == null)
                _logItemFragment = new LogItemFragment();
            if (_mapFragment == null)
                _mapFragment = new MapFragment();
        }
        findViewById(R.id.btnCall).setOnClickListener(view -> loadMainFragment(_callFragment, true, TAG_TAB_CALL));
        findViewById(R.id.btnMessages).setOnClickListener(view -> loadMainFragment(_messageGroupFragment, true, TAG_TAB_MESSAGES));
        findViewById(R.id.btnLog).setOnClickListener(view -> loadMainFragment(_logItemFragment, true, TAG_TAB_LOG));
        findViewById(R.id.btnMap).setOnClickListener(view -> loadMainFragment(_mapFragment, true, TAG_TAB_MAP));

        // BT/USB disconnect callbacks
        registerReceiver(onBluetoothDisconnected, new IntentFilter(BluetoothDevice.ACTION_ACL_DISCONNECTED));
        registerReceiver(onUsbDetached, new IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED));

        // keep screen on
        if (_sharedPreferences.getBoolean(PreferenceKeys.APP_KEEP_SCREEN_ON, false)) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }

        // no lock, auto screen on
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(_sharedPreferences.getBoolean(PreferenceKeys.APP_NO_LOCK, false));
            setTurnScreenOn(_sharedPreferences.getBoolean(PreferenceKeys.APP_TURN_SCREEN_ON, false));
        } else {
            if (_sharedPreferences.getBoolean(PreferenceKeys.APP_TURN_SCREEN_ON, false)) {
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
            }
            if (_sharedPreferences.getBoolean(PreferenceKeys.APP_NO_LOCK, false)) {
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);
            }
        }

        // double back to exit
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                long now = System.currentTimeMillis();

                if (_backPressedTimestamp + BACK_EXIT_MS_DELAY > now) {
                    exitApplication();
                } else {
                    Toast.makeText(
                            MainActivity.this,
                            "Press back again to exit",
                            Toast.LENGTH_SHORT
                    ).show();
                }

                _backPressedTimestamp = now;
            }
        });

        // load device id description mapping
        DeviceIdTools.loadDeviceIdMap(this);

        // initiate transport connection
        startTransportConnection();
    }

    public void loadMainFragment(Fragment fragment) {
        loadMainFragment(fragment, true);
    }

    private void loadMainFragment(Fragment fragment, boolean addToBackStack) {
        loadMainFragment(fragment, addToBackStack, fragment.getClass().getSimpleName());
    }

    private void loadMainFragment(Fragment fragment, boolean addToBackStack, String tag) {
        if (fragment == null || isFinishing() || isDestroyed())
            return;
        FragmentManager fragmentManager = getSupportFragmentManager();
        if (fragmentManager.isStateSaved())
            return;
        Fragment current = fragmentManager.findFragmentById(R.id.fragmentMain);
        if (current == fragment)
            return;
        if (current != null && current.getClass() == fragment.getClass() && fragment.getArguments() == null
                && (current.getArguments() == null || current.getArguments().isEmpty()))
            return;
        FragmentTransaction fragmentTransaction = fragmentManager.beginTransaction();
        fragmentTransaction.replace(R.id.fragmentMain, fragment, tag);
        if (addToBackStack)
            fragmentTransaction.addToBackStack(null);
        fragmentTransaction.commit();
    }

    private FragmentMenuHandler getActiveMenuFragment() {
        Fragment fragment = getSupportFragmentManager().findFragmentById(R.id.fragmentMain);
        if (fragment instanceof FragmentMenuHandler && fragment.isAdded())
            return (FragmentMenuHandler) fragment;
        return null;
    }

    @Override
    protected void onStart() {
        super.onStart();
        Log.i(TAG, "onStart()");
    }

    @Override
    protected void onStop() {
        super.onStop();
        Log.i(TAG, "onStop()");
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        Log.i(TAG, "onRestart()");
    }

    @Override
    protected void onDestroy() {
        onAppServiceStateChanged.removeCallbacksAndMessages(null);
        unbindAppService();
        unregisterReceiver(onBluetoothDisconnected);
        unregisterReceiver(onUsbDetached);
        super.onDestroy();
        Log.i(TAG, "onDestroy()");
    }

    @Override
    protected void onPause() {
        super.onPause();
        Log.i(TAG, "onPause()");
        isPaused = true;
    }

    @Override
    protected void onResume() {
        super.onResume();
        Log.i(TAG, "onResume()");
        isPaused = false;
        if (!AppService.isRunning && !_isConnecting) {
            _callFragment.setEnabled(false);
            startTransportConnection();
        }
    }

    private void exitApplication() {
        Log.i(TAG, "exitApplication()");
        _isAppExit = true;
        if (_appService != null) {
            _appService.stopRunning();
        }
    }

    private void restartApplication() {
        Log.i(TAG, "restartApplication()");
        _isAppRestart = true;
        if (_appService != null) {
            _appService.stopRunning();
        }
    }

    private void startTransportConnection() {
        TransportFactory.TransportType transportType = SettingsWrapper.getCurrentTransportType(_sharedPreferences);
        Log.i(TAG, "startTransportConnection(" +  transportType + ")");
        if (AppService.isRunning) {
            startAppService(AppService.transportType);
        } else if (PermissionsManager.requestPermissions(this)) {
            switch (transportType) {
                case LOOPBACK:
                    _textConnInfo.setText(R.string.main_status_loopback_test);
                    startAppService(TransportFactory.TransportType.LOOPBACK);
                    break;
                case SOUND_MODEM:
                    _textConnInfo.setText(R.string.main_status_sound_modem);
                    // start sound modem without rig cat usb connection
                    if (SettingsWrapper.isSoundModemRigDisabled(_sharedPreferences))
                        startAppService(TransportFactory.TransportType.SOUND_MODEM);
                    // otherwise try to connect with usb for cat ptt
                    else
                        startUsbConnectActivity();
                    break;
                case TCP_IP:
                    startTcpIpConnectActivity();
                    break;
                case USB:
                    startUsbConnectActivity();
                    break;
                case BLUETOOTH:
                case BLE:
                    startBluetoothConnectActivity();
                    break;
            }
        }
    }

    private final ActivityResultLauncher<Intent> _usbActivityLauncher = registerForActivityResult(
        new ActivityResultContracts.StartActivityForResult(),
        result -> {
            int resultCode = result.getResultCode();
            if (SettingsWrapper.isSoundModemEnabled(_sharedPreferences)) {
                _isRigCtlUsbConnected = resultCode == RESULT_OK;
                startAppService(TransportFactory.TransportType.SOUND_MODEM);
            } else if (resultCode == RESULT_CANCELED) {
                _textConnInfo.setText(R.string.main_status_loopback_test);
                startAppService(TransportFactory.TransportType.LOOPBACK);
            } else if (resultCode == RESULT_OK) {
                Intent data = result.getData();
                assert data != null;
                _textConnInfo.setText(data.getStringExtra("name"));
                startAppService(TransportFactory.TransportType.USB);
            }
        }
    );

    protected void startUsbConnectActivity() {
        _isConnecting = true;
        _isRigCtlUsbConnected = false;
        _usbActivityLauncher.launch(new Intent(this, UsbConnectActivity.class));
    }

    private final ActivityResultLauncher<Intent> _bluetoothActivityLauncher = registerForActivityResult(
        new ActivityResultContracts.StartActivityForResult(),
        result -> {
            int resultCode = result.getResultCode();
            if (resultCode == RESULT_CANCELED) {
                // fall back to loopback if bluetooth failed
                _textConnInfo.setText(R.string.main_status_loopback_test);
                startAppService(TransportFactory.TransportType.LOOPBACK);
            } else if (resultCode == RESULT_OK) {
                Intent data = result.getData();
                assert data != null;
                _textConnInfo.setText(data.getStringExtra("name"));
                if (_isBleEnabled) {
                    startAppService(TransportFactory.TransportType.BLE);
                } else {
                    startAppService(TransportFactory.TransportType.BLUETOOTH);
                }
            }
        }
    );

    protected void startBluetoothConnectActivity() {
        _isConnecting = true;
        Intent bluetoothConnectIntent;
        if (_isBleEnabled) {
            bluetoothConnectIntent = new Intent(this, BleConnectActivity.class);
        } else {
            bluetoothConnectIntent = new Intent(this, BluetoothConnectActivity.class);
        }
        _bluetoothActivityLauncher.launch(bluetoothConnectIntent);
    }

    private final ActivityResultLauncher<Intent> _tcpipActivityLauncher  = registerForActivityResult(
        new ActivityResultContracts.StartActivityForResult(),
        result -> {
            int resultCode = result.getResultCode();
            if (resultCode == RESULT_CANCELED) {
                // fall back to loopback if tcp/ip failed
                _textConnInfo.setText(R.string.main_status_loopback_test);
                startAppService(TransportFactory.TransportType.LOOPBACK);
            } else if (resultCode == RESULT_OK) {
                Intent data = result.getData();
                assert data != null;
                _textConnInfo.setText(data.getStringExtra("name"));
                startAppService(TransportFactory.TransportType.TCP_IP);
            }
        }
    );

    protected void startTcpIpConnectActivity() {
        _isConnecting = true;
        _tcpipActivityLauncher.launch(new Intent(this, TcpIpConnectActivity.class));
    }

    private final ActivityResultLauncher<Intent> _recorderActivityLauncher  = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> { });

    protected void startRecorderActivity() {
        _recorderActivityLauncher.launch(new Intent(this, RecorderActivity.class));
    }

    private final ActivityResultLauncher<Intent> _settingsActivityLauncher  = registerForActivityResult(
        new ActivityResultContracts.StartActivityForResult(), result -> restartApplication());

    protected void startSettingsActivity() {
        _settingsActivityLauncher.launch(new Intent(this, SettingsActivity.class));
    }

    private void bindAppService() {
        if (_isServiceBound)
            return;
        if (bindService(new Intent(this, AppService.class), this, Context.BIND_AUTO_CREATE)) {
            _isServiceBound = true;
        } else {
            Log.e(TAG, "Service does not exists or no access");
        }
    }

    private void unbindAppService() {
        if (!_isServiceBound)
            return;
        unbindService(this);
        _isServiceBound = false;
        _appService = null;
    }

    private void startAppService(TransportFactory.TransportType transportType) {
        Log.i(TAG, "Starting app service processing: " + transportType.toString());

        ProtocolFactory.ProtocolType protocolType = ProtocolFactory.getBaseProtocolType(getApplicationContext());
        _callFragment.setEnabled(protocolType != ProtocolFactory.ProtocolType.KISS_PARROT);

        updateStatusText(protocolType);

        Intent serviceIntent = new Intent(this, AppService.class);
        serviceIntent.putExtra("transportType", transportType);
        serviceIntent.putExtra("callback", new Messenger(onAppServiceStateChanged));

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            startForegroundService(serviceIntent);
        else
            startService(serviceIntent);

        bindAppService();
    }

    private void stopAppService() {
        stopService(new Intent(this, AppService.class));
    }

    private void updateStatusText(ProtocolFactory.ProtocolType protocolType) {
        // protocol
        String status = "";

        // recording
        boolean recordingEnabled = _sharedPreferences.getBoolean(PreferenceKeys.CODEC2_RECORDING_ENABLED, false);
        if (recordingEnabled) {
            status += getString(R.string.recorder_status_label);
        }

        // scrambling
        if (SettingsWrapper.isKissScramblerEnabled(_sharedPreferences)) {
            status += getString(R.string.kiss_scrambler_label);
        }

        // rig CAT control
        String rigName = _sharedPreferences.getString(PreferenceKeys.PORTS_SOUND_MODEM_RIG, "Disabled");
        if (!rigName.equals("Disabled") && _isRigCtlUsbConnected) {
            status += getString(R.string.ports_sound_modem_rig_label);
        }

        // aprs
        boolean aprsEnabled = SettingsWrapper.isAprsEnabled(_sharedPreferences);
        if (aprsEnabled) {
            status += getString(R.string.aprs_label);

            // VoAX25
            boolean voax25Enabled = SettingsWrapper.isVoax25Enabled(_sharedPreferences);
            if (voax25Enabled) {
                status += getString(R.string.voax25_label);
            }
            // Lora aprs text packets
            boolean textPacketsEnabled = SettingsWrapper.isTextPacketsEnabled(_sharedPreferences);
            if (textPacketsEnabled) {
                status += getString(R.string.text_packets_label);
            }
            // Digirepeater
            boolean isDigirepeaterEnabled = _sharedPreferences.getBoolean(PreferenceKeys.AX25_DIGIREPEATER_ENABLED, false);
            if (isDigirepeaterEnabled) {
                status += getString(R.string.digirepeater_label);
            }
            // APRSIS
            boolean aprsisEnabled = SettingsWrapper.isAprsIsEnabled(_sharedPreferences);
            if (aprsisEnabled) {
                status += getString(R.string.aprsis_label);
            }
            // APRSIS rx gate
            boolean aprsisRxEnabled = _sharedPreferences.getBoolean(PreferenceKeys.APRS_IS_ENABLE_RX_GATE, false);
            if (aprsisRxEnabled) {
                status += getString(R.string.aprsis_label_rx_gate);
            }
            // APRSIS tx gate
            boolean aprsisTxEnabled = _sharedPreferences.getBoolean(PreferenceKeys.APRS_IS_ENABLE_TX_GATE, false);
            if (aprsisTxEnabled) {
                status += getString(R.string.aprsis_label_tx_gate);
            }
            // APRSIS my tx
            boolean aprsisSelfEnabled = _sharedPreferences.getBoolean(PreferenceKeys.APRS_IS_ENABLE_SELF, false);
            if (aprsisSelfEnabled) {
                status += getString(R.string.aprsis_label_self);
            }
        }

        if (_appService != null) {
            boolean isTracking = _appService.isTracking();
            if (isTracking) {
                status += getString(R.string.tracking_label);
            }
        }

        status = status.isEmpty() ? protocolType.toString() : protocolType.toString() + " " + status;

        String statusLine = AudioTools.getSpeedStatusText(_sharedPreferences, getResources()) + "•" + status;
        _textCodecMode.setText(statusLine);
    }

    private final BroadcastReceiver onBluetoothDisconnected = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (_appService != null && BluetoothSocketHandler.getSocket() != null && !_isTestMode) {
                Toast.makeText(MainActivity.this, R.string.bt_disconnected, Toast.LENGTH_LONG).show();
                _appService.stopRunning();
            }
        }
    };

    private final BroadcastReceiver onUsbDetached = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (_appService != null && UsbPortHandler.getPort() != null && !_isTestMode) {
                Toast.makeText(MainActivity.this, R.string.usb_detached, Toast.LENGTH_LONG).show();
                _appService.stopRunning();
            }
        }
    };

    private void updateStatusText() {
        if (AppService.isRunning && _appService != null) {
            updateStatusText(ProtocolFactory.getBaseProtocolType(getApplicationContext()));
        }
    }

    private void showTrackingMenu(View view) {
        PopupMenu popup = new PopupMenu(this, view);
        MenuInflater inflater = popup.getMenuInflater();
        Menu menu = popup.getMenu();
        inflater.inflate(R.menu.tracking_menu, menu);

        // adjust start/stop state
        MenuItem sendPositionItem = menu.findItem(R.id.send_position);
        MenuItem startTrackingItem = menu.findItem(R.id.start_tracking);
        if (sendPositionItem != null)
            sendPositionItem.setEnabled(_appService != null);
        if (startTrackingItem != null)
            startTrackingItem.setEnabled(_appService != null);
        if (AppService.isRunning && _appService != null && startTrackingItem != null) {
            if (_appService.isTracking()) {
                startTrackingItem.setTitle(R.string.menu_stop_tracking);
            } else {
                startTrackingItem.setTitle(R.string.menu_start_tracking);
            }
        }

        popup.setOnMenuItemClickListener(item -> {
            if (_appService == null)
                return true;
            int itemId = item.getItemId();
            if (itemId == R.id.send_position) {
                _appService.sendPosition();
                return true;
            } else if (itemId == R.id.start_tracking) {
                if (_appService.isTracking()) {
                    _appService.stopTracking();
                    item.setTitle(R.string.menu_start_tracking);
                } else {
                    _appService.startTracking();
                    item.setTitle(R.string.menu_stop_tracking);
                }
                return true;
            }
            return false;
        });
        popup.show();
    }

    private void showMainPopupMenu(View view) {
        PopupMenu popup = new PopupMenu(this, view);
        Menu menu = getMenu(popup);
        MenuCompat.setGroupDividerEnabled(menu, true);

        popup.setOnMenuItemClickListener(item -> {
            int itemId = item.getItemId();

            if (itemId == R.id.recorder) {
                startRecorderActivity();
                return true;
            }
            if (itemId == R.id.reconnect) {
                if (_appService != null) {
                    _appService.stopRunning();
                }
                return true;
            } else if (itemId == R.id.exit) {
                exitApplication();
                return true;
            }
            FragmentMenuHandler activeFragment = getActiveMenuFragment();
            if (activeFragment != null)
                return activeFragment.handleMenuItemClick(item);
            return false;
        });
        popup.show();
    }

    private Menu getMenu(PopupMenu popup) {
        MenuInflater inflater = popup.getMenuInflater();
        Menu menu = popup.getMenu();
        inflater.inflate(R.menu.main_menu, menu);
        FragmentMenuHandler activeFragment = getActiveMenuFragment();
        if (activeFragment != null) {
            activeFragment.handleMenuCreation(menu);
            menu.setGroupVisible(R.id.group_call, activeFragment instanceof CallFragment);
            menu.setGroupVisible(R.id.group_messages, activeFragment instanceof MessageGroupFragment);
            menu.setGroupVisible(R.id.group_log, activeFragment instanceof LogItemFragment);
            menu.setGroupVisible(R.id.group_map, activeFragment instanceof MapFragment);
        }
        return menu;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PermissionsManager.REQUEST_PERMISSIONS) {
            if (PermissionsManager.allGranted(grantResults)) {
                Toast.makeText(MainActivity.this, R.string.permissions_granted, Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(MainActivity.this, R.string.permissions_denied, Toast.LENGTH_SHORT).show();
                exitApplication();
                finish();
            }
        }
    }

    @Override
    public void onServiceConnected(ComponentName className, IBinder service) {
        Log.i(TAG, "Connected to app service");
        _appService = ((AppService.AppServiceBinder)service).getService();
        if (AppService.isRunning) {
            _textConnInfo.setText(_appService.getTransportName());
            updateStatusText();
        }
    }

    @Override
    public void onServiceDisconnected(ComponentName className) {
        Log.i(TAG, "Disconnected from app service");
        _appService = null;
    }

    private final Handler onAppServiceStateChanged = new Handler(Looper.getMainLooper()) {
        @SuppressLint("UnsafeIntentLaunch")
        @Override
        public void handleMessage(@NonNull Message msg) {
            if (isFinishing() || isDestroyed())
                return;
            _callFragment.onServiceMessage(msg);

            switch (AppMessage.values()[msg.what]) {
                case EV_CONNECTED:
                    Log.i(TAG, "EV_CONNECTED");
                    updateStatusText();
                    _isConnecting = false;
                    Toast.makeText(getBaseContext(), R.string.processor_connected, Toast.LENGTH_SHORT).show();
                    break;
                case EV_DISCONNECTED:
                    Log.i(TAG, "EV_DISCONNECTED");
                    updateStatusText();
                    // app restart, stop app service and restart ourselves
                    if (_isAppRestart) {
                        Log.i(TAG, "App restart");
                        unbindAppService();
                        stopAppService();
                        finish();
                        startActivity(getIntent());
                    // app exit, stop app service and finish
                    } else if (_isAppExit) {
                        Log.i(TAG, "App exit");
                        unbindAppService();
                        stopAppService();
                        finish();
                    // otherwise just reconnect if app is not on pause
                    } else if (!isPaused) {
                        Log.i(TAG, "App restart transport");
                        Toast.makeText(getBaseContext(), R.string.processor_disconnected, Toast.LENGTH_SHORT).show();
                        startTransportConnection();
                    }
                    break;
                case EV_LISTENING:
                    _textStatus.setText("");
                    break;
                case EV_TRANSMITTED_VOICE:
                case EV_VOICE_RECEIVED:
                    if (msg.obj != null) {
                        _textStatus.setText((String) msg.obj);
                    }
                    break;
                case EV_RECEIVING:
                case EV_RX_ERROR:
                case EV_TX_ERROR:
                    break;
                case EV_TEXT_MESSAGE_RECEIVED:
                case EV_DATA_RECEIVED:
                case EV_POSITION_RECEIVED:
                    if (msg.obj != null) {
                        String note = (String)msg.obj;
                        _textStatus.setText(note.split(":")[0]);
                    }
                    break;
                case EV_RX_RADIO_LEVEL:
                    if (msg.arg1 == 0 && msg.arg2 == 0) {
                        _textRssi.setText("");
                        _progressRssi.getProgressDrawable().setColorFilter(new PorterDuffColorFilter(Color.GRAY, PorterDuff.Mode.SRC_IN));
                        _progressRssi.setProgress(0);
                    } else if (msg.arg1 == 0) {
                        double snr = (double)msg.arg2 / 100.0;
                        _textRssi.setText(String.format(Locale.getDefault(), "%2.2f/", (double)msg.arg2 / 100.0));
                        _progressRssi.getProgressDrawable().setColorFilter(new PorterDuffColorFilter(Color.GREEN, PorterDuff.Mode.SRC_IN));
                        _progressRssi.setProgress((int) ((-110.0 + snr) - S_METER_S0_VALUE_DB));
                    } else {
                        _textRssi.setText(String.format(Locale.getDefault(), "%3d/%2.2f/", msg.arg1, (double)msg.arg2 / 100.0));
                        _progressRssi.getProgressDrawable().setColorFilter(new PorterDuffColorFilter(Color.GREEN, PorterDuff.Mode.SRC_IN));
                        _progressRssi.setProgress(msg.arg1 - S_METER_S0_VALUE_DB);
                    }
                    break;
                case EV_TELEMETRY:
                    if (msg.arg1 > 0) {
                        // NOTE, reuse status indicator for voltage
                        _textTelemetry.setText(String.format(Locale.getDefault(), "%2.2fV", (double)msg.arg1 / 100.0));
                    }
                    break;
                // same progress bar is reused for rx and tx levels
                case EV_RX_LEVEL:
                case EV_TX_LEVEL:
                    _progressAudioLevel.getProgressDrawable().setColorFilter(new PorterDuffColorFilter(AudioTools.colorFromAudioLevel(msg.arg1), PorterDuff.Mode.SRC_IN));
                    _progressAudioLevel.setProgress(msg.arg1 - AppWorker.getAudioMinLevel());
                    break;
                case EV_STARTED_TRACKING:
                case EV_STOPPED_TRACKING:
                    updateStatusText(ProtocolFactory.getBaseProtocolType(getApplicationContext()));
                    break;
            }
        }
    };
}