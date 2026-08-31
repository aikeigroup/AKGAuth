package net.aikeigroup.akgauth.api.events;

import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Dipanggil sebelum proses auth dimulai untuk seorang pemain (setelah join & freeze).
 */
public class PlayerPreAuthEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    private final Player player;

    public PlayerPreAuthEvent(Player player) {
        this.player = player;
    }

    @Nullable
    public Player getPlayer() {
        return player;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
