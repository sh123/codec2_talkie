package com.radio.codec2talkie.ui;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.IBinder;
import android.util.Log;

import androidx.appcompat.app.AppCompatActivity;

import com.radio.codec2talkie.app.AppService;

public class AppCompatActivityWithServiceConnection extends BaseActivity implements ServiceConnection {

    private static final String TAG = AppCompatActivityWithServiceConnection.class.getSimpleName();

    private AppService _appService;
    private boolean _isServiceBound = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        bindAppService();
    }

    @Override
    protected void onDestroy() {
        unbindAppService();
        super.onDestroy();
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

    @Override
    public void onServiceConnected(ComponentName name, IBinder service) {
        Log.i(TAG, "Connected to app service");
        _appService = ((AppService.AppServiceBinder)service).getService();
    }

    @Override
    public void onServiceDisconnected(ComponentName name) {
        Log.i(TAG, "Disconnected from app service");
        _appService = null;
    }

    protected AppService getService() {
        return _appService;
    }
}
