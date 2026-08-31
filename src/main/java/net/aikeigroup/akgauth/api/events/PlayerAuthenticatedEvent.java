package net.aikeigroup.akgauth.api.events;

import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Dipanggil setelah pemain berhasil autentikasi (login / register / auto-login premium).
 */
public class PlayerAuthenticatedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    private final Player player;
    private final boolean premium;

    public PlayerAuthenticatedEvent(Player player, boolean premium) {
        this.player = player;
        this.premium = premium;
    }

    @Nullable
    public Player getPlayer() {
        return player;
    }

    public boolean isPremium() {
        return premium;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
