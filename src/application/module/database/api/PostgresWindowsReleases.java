package application.module.database.api;

import application.module.database.utils.DatabaseConfigurationUtils;
import application.module.database.utils.DatabaseConfigurationUtils.ProgressListener;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** EDB's published Windows x64 PostgreSQL archives and SHA-256 checksums. */
public final class PostgresWindowsReleases {
    public static final String RELEASE_PAGE = "https://www.enterprisedb.com/download-postgresql-binaries";
    private static final String ARCHIVE_PREFIX = "https://get.enterprisedb.com/postgresql/postgresql-";
    private static final Pattern CHECKSUM_LINK = Pattern.compile(
            "https://get\\.enterprisedb\\.com/postgresql/postgresql-(\\d{1,2})\\.(\\d{1,3})-(\\d{1,3})"
                    + "-windows-x64-binaries\\.zip\\.sha256");

    private PostgresWindowsReleases() {
    }

    public record Release(String major, String minor, String revision, String archiveUrl) {
        public Release {
            java.util.Objects.requireNonNull(major, "major");
            java.util.Objects.requireNonNull(minor, "minor");
            java.util.Objects.requireNonNull(revision, "revision");
            java.util.Objects.requireNonNull(archiveUrl, "archiveUrl");
        }

        public String version() {
            return major + "." + minor + "." + revision;
        }
    }

    /** Parses only vendor-hosted checksummed archive links. */
    public static List<Release> parse(String html) {
        Map<String, Release> releases = new LinkedHashMap<>();
        Matcher matcher = CHECKSUM_LINK.matcher(html);
        while (matcher.find()) {
            int major = Integer.parseInt(matcher.group(1));
            int minor = Integer.parseInt(matcher.group(2));
            if (major < 16 || (major == 16 && minor < 9)) {
                continue;
            }
            Release release = new Release(matcher.group(1), matcher.group(2), matcher.group(3),
                    matcher.group().substring(0, matcher.group().length() - ".sha256".length()));
            releases.putIfAbsent(release.version(), release);
        }
        return new ArrayList<>(releases.values());
    }

    public static List<Release> fetch() throws IOException {
        List<Release> releases = parse(readText(RELEASE_PAGE, 4_000_000));
        if (releases.isEmpty()) {
            throw new IOException("The vendor did not list any checksummed Windows PostgreSQL archives.");
        }
        return releases;
    }

    public static String checksum(Release release) throws IOException {
        validateRelease(release);
        String text = readText(release.archiveUrl() + ".sha256", 1024).trim();
        Matcher matcher = Pattern.compile("^([0-9a-fA-F]{64})(?:\\s+\\S+)?$").matcher(text);
        if (!matcher.matches()) {
            throw new IOException("The vendor returned an invalid PostgreSQL checksum.");
        }
        return matcher.group(1).toLowerCase(java.util.Locale.ROOT);
    }

    private static void validateRelease(Release release) throws IOException {
        if (release == null || !release.major().matches("\\d{1,2}")
                || !release.minor().matches("\\d{1,3}") || !release.revision().matches("\\d{1,3}")
                || !release.archiveUrl().equals(ARCHIVE_PREFIX + release.major() + "." + release.minor()
                        + "-" + release.revision() + "-windows-x64-binaries.zip")) {
            throw new IOException("Invalid PostgreSQL vendor archive URL.");
        }
    }

    public static void download(Release release, Path target, ProgressListener listener) throws IOException {
        download(release, target, listener, null);
    }

    /**
     * Downloads a vendor archive, with cooperative cancellation.
     * <p>
     * When {@code token} is cancelled mid-transfer the read loop aborts with an
     * {@link IOException}; the caller is responsible for removing the partial file.
     * </p>
     *
     * @param release  the release to download (must be non-null and valid)
     * @param target   the destination archive path (parent directory must exist)
     * @param listener progress callback (may be null)
     * @param token    cooperative cancellation token (may be null)
     * @throws IOException if the request fails, the transfer is incomplete, or it is cancelled
     */
    public static void download(Release release, Path target, ProgressListener listener,
            DatabaseConfigurationUtils.CancelToken token) throws IOException {
        validateRelease(release);
        HttpURLConnection connection = (HttpURLConnection) URI.create(release.archiveUrl()).toURL().openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(60000);
        connection.setRequestProperty("User-Agent", "SignumNode-ConfigTool/1.0");
        try {
            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                throw new IOException("PostgreSQL download failed (HTTP " + status + ").");
            }
            long totalSize = connection.getContentLengthLong();
            long copied = 0;
            try (var input = connection.getInputStream(); var output = Files.newOutputStream(target)) {
                byte[] buffer = new byte[65536];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (token != null && token.isCancelled()) {
                        throw new IOException("PostgreSQL download cancelled");
                    }
                    output.write(buffer, 0, count);
                    copied += count;
                    if (totalSize > 0) {
                        listener.onProgress("Downloading PostgreSQL...", (int) Math.min(100, copied * 100 / totalSize));
                    }
                }
            }
            if (totalSize >= 0 && copied != totalSize) {
                throw new IOException("PostgreSQL download was incomplete.");
            }
        } finally {
            connection.disconnect();
        }
    }

    private static String readText(String url, int limit) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setRequestProperty("User-Agent", "SignumNode-ConfigTool/1.0");
        try {
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                throw new IOException("PostgreSQL release request failed (HTTP " + connection.getResponseCode() + ").");
            }
            try (var input = connection.getInputStream()) {
                byte[] data = input.readNBytes(limit + 1);
                if (data.length > limit) {
                    throw new IOException("PostgreSQL release response is too large.");
                }
                return new String(data, StandardCharsets.UTF_8);
            }
        } finally {
            connection.disconnect();
        }
    }
}
