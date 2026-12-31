package com.fish.shot;

import android.content.ComponentName;
import android.content.Intent;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Quick Settings tile: tap to start/stop recording. No floating window in the video. */
public class RecordTileService extends TileService {
    private static RecordTileService listening;

    @Override
    public void onStartListening() {
        listening = this;
        update();
    }

    @Override
    public void onStopListening() {
        listening = null;
    }

    @Override
    public void onClick() {
        Intent i = new Intent(this, ShotService.class);
        i.setAction(ShotService.ACTION_TOGGLE_RECORD);
        startForegroundService(i);
        // Give the service a moment to flip state, then refresh the tile.
        new android.os.Handler(android.os.Looper.getMainLooper())
                .postDelayed(this::update, 600);
    }

    private void update() {
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean rec = ShotService.isRecording();
        tile.setState(rec ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        tile.setLabel(rec ? "停止录屏" : "录屏");
        tile.updateTile();
    }

    public static void refresh(android.content.Context context) {
        if (listening != null) {
            listening.update();
        } else {
            try {
                requestListeningState(context, new ComponentName(context, RecordTileService.class));
            } catch (Exception ignored) {}
        }
    }
}
