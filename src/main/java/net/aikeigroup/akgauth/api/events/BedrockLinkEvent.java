package net.aikeigroup.akgauth.api.events;

import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Dipanggil setelah akun Bedrock ditautkan ke akun Java.
 */
public class BedrockLinkEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    private final Player javaPlayer;
    private final Player bedrockPlayer;

    public BedrockLinkEvent(Player javaPlayer, Player bedrockPlayer) {
        this.javaPlayer = javaPlayer;
        this.bedrockPlayer = bedrockPlayer;
    }

    @Nullable
    public Player getJavaPlayer() {
        return javaPlayer;
    }

    @Nullable
    public Player getBedrockPlayer() {
        return bedrockPlayer;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
