package com.shashank.httpserver.config;

import java.nio.file.Path;

/**
 * Immutable runtime configuration for the Core Java HTTP server and baseline modes.
 *
 * <p>Supports CLI overrides via {@link #fromArgs(String[])} and programmatic construction via
 * {@link Builder} for tests and load benchmarks.
 */
public final class ServerConfig {

    public enum ServerMode {
        THREAD_POOL("threadpool"),
        MULTI_THREADED("multithreaded"),
        SINGLE_THREADED("singlethreaded");

        private final String flag;

        ServerMode(String flag) {
            this.flag = flag;
        }

        public String flag() {
            return flag;
        }

        public static ServerMode parse(String value) {
            String normalized = value.trim().toLowerCase(java.util.Locale.ROOT);
            for (ServerMode mode : values()) {
                if (mode.flag.equals(normalized) || mode.name().equalsIgnoreCase(normalized)) {
                    return mode;
                }
            }
            throw new IllegalArgumentException(
                    "Unknown server mode '" + value + "'. Expected: threadpool, multithreaded, or singlethreaded.");
        }
    }

    private final String host;
    private final int port;
    private final ServerMode mode;
    private final int corePoolSize;
    private final int maxPoolSize;
    private final int queueCapacity;
    private final int acceptBacklog;
    private final int socketReadTimeoutMs;
    private final int keepAliveMaxRequests;
    private final int maxHeaderBytes;
    private final int maxBodyBytes;
    private final Path staticRoot;
    private final boolean cacheEnabled;
    private final int cacheMaxEntries;
    private final int cacheMaxFileBytes;
    private final boolean quiet;

    private ServerConfig(Builder builder) {
        this.host = builder.host;
        this.port = builder.port;
        this.mode = builder.mode;
        this.corePoolSize = builder.corePoolSize;
        this.maxPoolSize = builder.maxPoolSize;
        this.queueCapacity = builder.queueCapacity;
        this.acceptBacklog = builder.acceptBacklog;
        this.socketReadTimeoutMs = builder.socketReadTimeoutMs;
        this.keepAliveMaxRequests = builder.keepAliveMaxRequests;
        this.maxHeaderBytes = builder.maxHeaderBytes;
        this.maxBodyBytes = builder.maxBodyBytes;
        this.staticRoot = builder.staticRoot;
        this.cacheEnabled = builder.cacheEnabled;
        this.cacheMaxEntries = builder.cacheMaxEntries;
        this.cacheMaxFileBytes = builder.cacheMaxFileBytes;
        this.quiet = builder.quiet;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static ServerConfig fromArgs(String[] args) {
        Builder builder = builder();
        for (String arg : args) {
            if ("--quiet".equals(arg) || "-q".equals(arg)) {
                builder.quiet(true);
                continue;
            }
            if (!arg.startsWith("--") || !arg.contains("=")) {
                if ("--help".equals(arg) || "-h".equals(arg)) {
                    throw new HelpRequestedException();
                }
                throw new IllegalArgumentException("Unrecognized argument: " + arg);
            }
            int eq = arg.indexOf('=');
            String key = arg.substring(2, eq).trim().toLowerCase(java.util.Locale.ROOT);
            String val = arg.substring(eq + 1).trim();
            switch (key) {
                case "host" -> builder.host(val);
                case "port" -> builder.port(Integer.parseInt(val));
                case "mode" -> builder.mode(ServerMode.parse(val));
                case "core-threads" -> builder.corePoolSize(Integer.parseInt(val));
                case "max-threads" -> builder.maxPoolSize(Integer.parseInt(val));
                case "queue-capacity" -> builder.queueCapacity(Integer.parseInt(val));
                case "backlog" -> builder.acceptBacklog(Integer.parseInt(val));
                case "read-timeout-ms" -> builder.socketReadTimeoutMs(Integer.parseInt(val));
                case "keep-alive-max" -> builder.keepAliveMaxRequests(Integer.parseInt(val));
                case "max-body-bytes" -> builder.maxBodyBytes(Integer.parseInt(val));
                case "static-dir" -> builder.staticRoot(Path.of(val));
                case "cache" -> builder.cacheEnabled(Boolean.parseBoolean(val));
                case "quiet" -> builder.quiet(Boolean.parseBoolean(val));
                default -> throw new IllegalArgumentException("Unknown option --" + key);
            }
        }
        return builder.build();
    }

    public String host() {
        return host;
    }

    public int port() {
        return port;
    }

    public ServerMode mode() {
        return mode;
    }

    public int corePoolSize() {
        return corePoolSize;
    }

    public int maxPoolSize() {
        return maxPoolSize;
    }

    public int queueCapacity() {
        return queueCapacity;
    }

    public int acceptBacklog() {
        return acceptBacklog;
    }

    public int socketReadTimeoutMs() {
        return socketReadTimeoutMs;
    }

    public int keepAliveMaxRequests() {
        return keepAliveMaxRequests;
    }

    public int maxHeaderBytes() {
        return maxHeaderBytes;
    }

    public int maxBodyBytes() {
        return maxBodyBytes;
    }

    public Path staticRoot() {
        return staticRoot;
    }

    public boolean cacheEnabled() {
        return cacheEnabled;
    }

    public int cacheMaxEntries() {
        return cacheMaxEntries;
    }

    public int cacheMaxFileBytes() {
        return cacheMaxFileBytes;
    }

    public boolean quiet() {
        return quiet;
    }

    public static final class HelpRequestedException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    public static final class Builder {
        private final int cpus = Math.max(2, Runtime.getRuntime().availableProcessors());
        private String host = "0.0.0.0";
        private int port = 8080;
        private ServerMode mode = ServerMode.THREAD_POOL;
        private int corePoolSize = Math.max(256, cpus * 16);
        private int maxPoolSize = Math.max(512, cpus * 32);
        private int queueCapacity = 2048;
        private int acceptBacklog = 1024;
        private int socketReadTimeoutMs = 10_000;
        private int keepAliveMaxRequests = 100;
        private int maxHeaderBytes = 16 * 1024;
        private int maxBodyBytes = 2 * 1024 * 1024;
        private Path staticRoot = Path.of("public");
        private boolean cacheEnabled = true;
        private int cacheMaxEntries = 256;
        private int cacheMaxFileBytes = 1024 * 1024;
        private boolean quiet = false;

        public Builder host(String host) {
            this.host = host;
            return this;
        }

        public Builder port(int port) {
            if (port < 0 || port > 65535) {
                throw new IllegalArgumentException("Port must be between 0 and 65535");
            }
            this.port = port;
            return this;
        }

        public Builder mode(ServerMode mode) {
            this.mode = mode;
            return this;
        }

        public Builder corePoolSize(int corePoolSize) {
            if (corePoolSize < 1) {
                throw new IllegalArgumentException("corePoolSize must be >= 1");
            }
            this.corePoolSize = corePoolSize;
            return this;
        }

        public Builder maxPoolSize(int maxPoolSize) {
            if (maxPoolSize < 1) {
                throw new IllegalArgumentException("maxPoolSize must be >= 1");
            }
            this.maxPoolSize = maxPoolSize;
            return this;
        }

        public Builder queueCapacity(int queueCapacity) {
            if (queueCapacity < 1) {
                throw new IllegalArgumentException("queueCapacity must be >= 1");
            }
            this.queueCapacity = queueCapacity;
            return this;
        }

        public Builder acceptBacklog(int acceptBacklog) {
            if (acceptBacklog < 1) {
                throw new IllegalArgumentException("acceptBacklog must be >= 1");
            }
            this.acceptBacklog = acceptBacklog;
            return this;
        }

        public Builder socketReadTimeoutMs(int socketReadTimeoutMs) {
            if (socketReadTimeoutMs < 100) {
                throw new IllegalArgumentException("socketReadTimeoutMs must be >= 100");
            }
            this.socketReadTimeoutMs = socketReadTimeoutMs;
            return this;
        }

        public Builder keepAliveMaxRequests(int keepAliveMaxRequests) {
            if (keepAliveMaxRequests < 1) {
                throw new IllegalArgumentException("keepAliveMaxRequests must be >= 1");
            }
            this.keepAliveMaxRequests = keepAliveMaxRequests;
            return this;
        }

        public Builder maxHeaderBytes(int maxHeaderBytes) {
            this.maxHeaderBytes = maxHeaderBytes;
            return this;
        }

        public Builder maxBodyBytes(int maxBodyBytes) {
            this.maxBodyBytes = maxBodyBytes;
            return this;
        }

        public Builder staticRoot(Path staticRoot) {
            this.staticRoot = staticRoot;
            return this;
        }

        public Builder cacheEnabled(boolean cacheEnabled) {
            this.cacheEnabled = cacheEnabled;
            return this;
        }

        public Builder cacheMaxEntries(int cacheMaxEntries) {
            this.cacheMaxEntries = cacheMaxEntries;
            return this;
        }

        public Builder cacheMaxFileBytes(int cacheMaxFileBytes) {
            this.cacheMaxFileBytes = cacheMaxFileBytes;
            return this;
        }

        public Builder quiet(boolean quiet) {
            this.quiet = quiet;
            return this;
        }

        public ServerConfig build() {
            if (maxPoolSize < corePoolSize) {
                maxPoolSize = corePoolSize;
            }
            return new ServerConfig(this);
        }
    }
}
