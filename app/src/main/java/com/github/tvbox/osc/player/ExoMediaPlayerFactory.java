package com.github.tvbox.osc.player;

import android.content.Context;

import xyz.doikki.videoplayer.player.PlayerFactory;

public class ExoMediaPlayerFactory extends PlayerFactory<ExoPlayer> {

    private final boolean live;

    private ExoMediaPlayerFactory(boolean live) {
        this.live = live;
    }

    public static ExoMediaPlayerFactory create(boolean live) {
        return new ExoMediaPlayerFactory(live);
    }

    @Override
    public ExoPlayer createPlayer(Context context) {
        return new ExoPlayer(context, live);
    }
}