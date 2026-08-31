package net.aikeigroup.akgauth.security;

import dev.samstevens.totp.code.CodeGenerator;
import dev.samstevens.totp.code.DefaultCodeGenerator;
import dev.samstevens.totp.code.DefaultCodeVerifier;
import dev.samstevens.totp.exceptions.QrGenerationException;
import dev.samstevens.totp.qr.QrData;
import dev.samstevens.totp.qr.ZxingPngQrGenerator;
import dev.samstevens.totp.secret.DefaultSecretGenerator;
import dev.samstevens.totp.time.SystemTimeProvider;
import net.aikeigroup.akgauth.AKGAuthPlugin;
import net.aikeigroup.akgauth.database.TwoFactorDAO;

import java.sql.SQLException;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

/**
 * 2FA berbasis TOTP (kompatibel Google Authenticator / Authy).
 */
public class TwoFactorAuth {

    private final AKGAuthPlugin plugin;
    private final DefaultSecretGenerator secretGenerator = new DefaultSecretGenerator();
    private final DefaultCodeVerifier verifier;

    public TwoFactorAuth(AKGAuthPlugin plugin) {
        this.plugin = plugin;
        this.verifier = new DefaultCodeVerifier(new DefaultCodeGenerator(), new SystemTimeProvider());
        this.verifier.setTimePeriod(30);
        this.verifier.setAllowedTimePeriodDiscrepancy(1);
    }

    public boolean isEnabled() {
        return plugin.getAkgauthConfig().is2faEnabled();
    }

    public String generateSecret() {
        return secretGenerator.generate();
    }

    /**
     * Aktifkan 2FA untuk uuid, return secret yang harus ditampilkan.
     */
    public String enable(UUID uuid) throws SQLException {
        String secret = generateSecret();
        new TwoFactorDAO(plugin).upsert(uuid, secret, true);
        return secret;
    }

    public void disable(UUID uuid) throws SQLException {
        new TwoFactorDAO(plugin).delete(uuid);
    }

    public boolean isEnabledFor(UUID uuid) throws SQLException {
        if (!isEnabled()) return false;
        Optional<TwoFactorDAO.TwoFactorRow> row = new TwoFactorDAO(plugin).findByUuid(uuid);
        return row.isPresent() && row.get().enabled();
    }

    public boolean verifyCode(UUID uuid, String code) throws SQLException {
        if (code == null || code.isBlank()) return false;
        Optional<TwoFactorDAO.TwoFactorRow> row = new TwoFactorDAO(plugin).findByUuid(uuid);
        if (row.isEmpty() || !row.get().enabled()) return false;
        return verifier.isValidCode(row.get().secret(), code.replace(" ", ""));
    }

    /**
     * Generate data URI QR untuk ditampilkan / dipakai plugin lain.
     */
    public String qrDataUri(UUID uuid, String secret) {
        try {
            QrData data = new QrData.Builder()
                    .label(plugin.getAkgauthConfig().get2faIssuer() + ":" + uuid)
                    .secret(secret)
                    .issuer(plugin.getAkgauthConfig().get2faIssuer())
                    .algorithm(dev.samstevens.totp.code.HashingAlgorithm.SHA1)
                    .digits(6)
                    .period(30)
                    .build();
            ZxingPngQrGenerator generator = new ZxingPngQrGenerator();
            byte[] png = generator.generate(data);
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(png);
        } catch (QrGenerationException e) {
            return "";
        }
    }
}
