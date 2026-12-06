package com.kumarsunil.netalerthindi;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent != null ? intent.getAction() : null;
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            return;
        }
        Intent svc = new Intent(context, NetworkWatchService.class);
        svc.putExtra(NetworkWatchService.EXTRA_BOOT, Intent.ACTION_BOOT_COMPLETED.equals(action));
        context.startForegroundService(svc);
    }
}
