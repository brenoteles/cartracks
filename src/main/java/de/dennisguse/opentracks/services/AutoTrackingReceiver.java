package de.dennisguse.opentracks.services;

import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import de.dennisguse.opentracks.util.AutoStart;
import de.dennisguse.opentracks.util.CarBluetooth;
import de.dennisguse.opentracks.util.CarNotifications;
import de.dennisguse.opentracks.util.CarOffReminder;

/**
 * Reacts only to the Bluetooth device the user picked as "the car" (Ajustes). Connecting starts the
 * trip when location is allowed "all the time" (Android 14+ refuses a location foreground service
 * started in the background otherwise); without it, a one-tap "Iniciar viagem" notification.
 * Disconnecting (engine off) ends the trip and saves the parking spot.
 */
public class AutoTrackingReceiver extends BroadcastReceiver {
    private static final String TAG = AutoTrackingReceiver.class.getSimpleName();

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) {
            return;
        }
        BluetoothDevice device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
        String carAddress = CarBluetooth.INSTANCE.address(context);
        if (device == null || carAddress == null || !carAddress.equalsIgnoreCase(device.getAddress())) {
            return;
        }

        String action = intent.getAction();
        boolean recording = QuickControls.INSTANCE.isRecording(context);
        Log.i(TAG, "Car Bluetooth " + action + ", recording=" + recording);

        if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(action) && !recording) {
            String carName = CarBluetooth.INSTANCE.name(context);
            if (AutoStart.INSTANCE.onBluetooth(context) && AutoStart.INSTANCE.hasBackgroundLocation(context)) {
                // the recording notification shows that it started; offer the tap only if Android refused
                Context app = context.getApplicationContext();
                AutoStart.INSTANCE.start(app, ok -> {
                    if (!ok) CarNotifications.carConnected(app, carName);
                    return kotlin.Unit.INSTANCE;
                });
            } else {
                CarNotifications.carConnected(context, carName);
            }
        } else if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(action)) {
            CarNotifications.clearCarConnected(context);
            boolean remind = CarOffReminder.INSTANCE.isEnabled(context);
            if (recording) {
                // receivers may not bind services themselves; the running recording service keeps the app alive
                Context app = context.getApplicationContext();
                TrackRecordingServiceConnection.execute(app, (service, connection) -> {
                    service.endTripAndPark(remind ? null : "Bluetooth do carro desligado. Viagem e local de estacionamento salvos.");
                    if (remind) CarNotifications.carOffReminder(app, true);
                });
            } else if (remind) {
                CarNotifications.carOffReminder(context, false);
            }
        }
    }
}
