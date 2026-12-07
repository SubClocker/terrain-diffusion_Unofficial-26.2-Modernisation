package com.github.xandergos.terraindiffusionmc.weather;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;

/** In-game tests of WP1 ({@code /td-weather selftest [id]}): Y2, W5, WH1-WH6, J1. */
public final class WeatherSelfTest {
    private WeatherSelfTest() {}

    static final String[] IDS = {"all"};

    static int run(CommandSourceStack src, String id) {
        src.sendFailure(Component.literal("No self-tests yet."));
        return 0;
    }
}
