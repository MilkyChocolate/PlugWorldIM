package io.github.milkychocolate.plugworldim.auth;
import org.springframework.security.crypto.bcrypt.BCrypt;
public final class PasswordHash {
    private PasswordHash() {}
    public static String create(String password){return BCrypt.hashpw(Tokens.hash("plugworldim-password-v1:"+password),BCrypt.gensalt(10));}
    public static boolean matches(String password,String stored){return BCrypt.checkpw(Tokens.hash("plugworldim-password-v1:"+password),stored);}
}
