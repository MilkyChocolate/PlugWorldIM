package io.github.milkychocolate.plugworldim;

public enum ServiceRole {
    GATEWAY, CORE;

    public static ServiceRole parse(String[] args) {
        if (args.length != 1) {
            throw new IllegalArgumentException("Exactly one role is required: gateway or core");
        }
        return switch (args[0]) {
            case "gateway" -> GATEWAY;
            case "core" -> CORE;
            default -> throw new IllegalArgumentException("Unknown role; expected gateway or core");
        };
    }

    public String id() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
