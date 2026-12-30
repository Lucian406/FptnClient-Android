package org.fptn.vpn.database.entity;

import androidx.room.ColumnInfo;
import androidx.room.Entity;
import androidx.room.PrimaryKey;

import org.fptn.vpn.database.security.SecureString;

import lombok.NoArgsConstructor;

/**
 * Stores user FPTN tokens.
 *
 * One token = one "account" (username) with a set of servers.
 * A token with isVisible=true has its servers displayed in the dropdown list on the home screen.
 */
@Entity(tableName = "token_table")
@NoArgsConstructor
public class TokenEntity {
    @PrimaryKey(autoGenerate = true)
    private int id;

    @ColumnInfo(name = "serviceName")
    private String serviceName;

    @ColumnInfo(name = "rawToken", defaultValue = "")
    private SecureString rawToken;

    @ColumnInfo(name = "username", defaultValue = "")
    private String username;

    @ColumnInfo(name = "password", defaultValue = "")
    private SecureString password;

    /** true if the servers associated with this token should be displayed in the general list on the home screen */
    @ColumnInfo(name = "isVisible", defaultValue = "1")
    private boolean isVisible;

    @ColumnInfo(name = "createdAt", defaultValue = "0")
    private long createdAt;

    @ColumnInfo(name = "updatedAt", defaultValue = "0")
    private long updatedAt;

    public TokenEntity(int id, String serviceName, String rawToken, String username,
                       String password, boolean isVisible, long createdAt, long updatedAt) {
        this.id = id;
        this.serviceName = serviceName;
        this.rawToken = SecureString.of(rawToken);
        this.username = username;
        this.password = SecureString.of(password);
        this.isVisible = isVisible;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public int getId() { return id; }
    public void setId(int id) { this.id = id; }
    public String getServiceName() { return serviceName; }
    public void setServiceName(String serviceName) { this.serviceName = serviceName; }
    public SecureString getRawToken() { return rawToken; }
    public void setRawToken(SecureString rawToken) { this.rawToken = rawToken; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public SecureString getPassword() { return password; }
    public void setPassword(SecureString password) { this.password = password; }
    public String getRawTokenValue() { return rawToken == null ? null : rawToken.getValue(); }
    public String getPasswordValue() { return password == null ? null : password.getValue(); }
    public boolean isVisible() { return isVisible; }
    public void setVisible(boolean visible) { isVisible = visible; }
    public long getCreatedAt() { return createdAt; }
    public void setCreatedAt(long createdAt) { this.createdAt = createdAt; }
    public long getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(long updatedAt) { this.updatedAt = updatedAt; }
}