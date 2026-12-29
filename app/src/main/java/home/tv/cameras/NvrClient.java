package home.tv.cameras;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.*;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.*;
import org.xml.sax.InputSource;

/** Hikvision read-only ISAPI client. POST is used only for recording searches. */
public final class NvrClient {
  public static final class Channel {
    public final int number;
    public final String name, codec;
    public final Boolean online;

    public Channel(int n, String s, String c, Boolean o) {
      number = n;
      name = s;
      codec = c;
      online = o;
    }

    public String label() {
      return name.isBlank() || name.equals(String.valueOf(number * 100 + 1))
          ? "Camera " + number
          : name;
    }
  }

  public static final class Clip {
    public final Instant start, end;
    public final String playbackUri;

    public Clip(Instant s, Instant e, String u) {
      start = s;
      end = e;
      playbackUri = u;
    }
  }

  public static final class SearchPage {
    public final List<Clip> clips;
    public final boolean more;

    public SearchPage(List<Clip> c, boolean m) {
      clips = c;
      more = m;
    }
  }

  public static final class AuthException extends IOException {
    public AuthException() {
      super("Recorder rejected the login or denied viewing access.");
    }
  }

  private final String host, user, password;
  private final int port, rtspPort;
  private final ZoneId recordingZone;
  private Map<String, String> challenge;
  private int nonceCount;

  public NvrClient(String h, int p, int rp, String u, String pw) {
    this(h, p, rp, u, pw, ZoneOffset.UTC);
  }

  public NvrClient(String h, int p, int rp, String u, String pw, ZoneId wireZone) {
    recordingZone = wireZone;
    host = h;
    port = p;
    rtspPort = rp;
    user = u;
    password = pw;
  }

  public String model() throws Exception {
    return field(
        xml(request("GET", "/ISAPI/System/deviceInfo", null)).getDocumentElement(), "model");
  }

  public List<Channel> channels() throws Exception {
    Document d = xml(request("GET", "/ISAPI/Streaming/channels", null));
    Map<Integer, Boolean> online = new HashMap<>();
    try {
      Document statuses =
          xml(request("GET", "/ISAPI/ContentMgmt/InputProxy/channels/status", null));
      for (Element e : elements(statuses, "InputProxyChannelStatus")) {
        String s = field(e, "online");
        if (!s.isEmpty()) online.put(Integer.parseInt(field(e, "id")), Boolean.valueOf(s));
      }
    } catch (Exception ignored) {
      /* Optional: some viewing accounts cannot read proxy status. */
    }
    List<Channel> out = new ArrayList<>();
    for (Element e : elements(d, "StreamingChannel")) {
      int id = parseInt(field(e, "id"), 0);
      if (id < 100 || id % 100 != 1) continue;
      int n = id / 100;
      out.add(new Channel(n, field(e, "channelName"), field(e, "videoCodecType"), online.get(n)));
    }
    out.sort(Comparator.comparingInt(c -> c.number));
    return out;
  }

  public SearchPage search(int channel, Instant start, Instant end, String searchId, int offset)
      throws Exception {
    // Some recorder firmware represents local wall time with a literal Z.
    // Keep this quirk at the protocol boundary; the rest of the app uses real instants.
    String body = searchXml(channel, wireInstant(start), wireInstant(end), searchId, offset);
    SearchPage raw = parseSearch(request("POST", "/ISAPI/ContentMgmt/search", body));
    List<Clip> adjusted = new ArrayList<>();
    for (Clip c : raw.clips)
      adjusted.add(new Clip(fromWire(c.start), fromWire(c.end), c.playbackUri));
    return new SearchPage(adjusted, raw.more);
  }

  Instant wireInstant(Instant time) {
    return time.atZone(recordingZone).toLocalDateTime().toInstant(ZoneOffset.UTC);
  }

  Instant fromWire(Instant time) {
    return time.atZone(ZoneOffset.UTC).toLocalDateTime().atZone(recordingZone).toInstant();
  }

  public static String searchXml(int channel, Instant start, Instant end, String id, int offset) {
    return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><CMSearchDescription version=\"1.0\""
        + " xmlns=\"http://www.hikvision.com/ver20/XMLSchema\"><searchID>"
        + escape(id)
        + "</searchID><trackList><trackID>"
        + (channel * 100 + 1)
        + "</trackID></trackList><timeSpanList><timeSpan><startTime>"
        + start
        + "</startTime><endTime>"
        + end
        + "</endTime></timeSpan></timeSpanList><maxResults>40</maxResults><searchResultPostion>"
        + offset
        + "</searchResultPostion><metadataList><metadataDescriptor>//recordType.meta.std-cgi.com</metadataDescriptor></metadataList></CMSearchDescription>";
  }

  public static SearchPage parseSearch(String body) throws Exception {
    Document d = xml(body);
    String status = field(d.getDocumentElement(), "responseStatusStrg");
    if ("ResponseStatus".equals(d.getDocumentElement().getLocalName())
        || ("false".equalsIgnoreCase(field(d.getDocumentElement(), "responseStatus"))
            && !"NO MATCHES".equalsIgnoreCase(status))) {
      throw new IOException("Recorder could not complete the recording search.");
    }
    List<Clip> out = new ArrayList<>();
    for (Element e : elements(d, "searchMatchItem")) {
      String uri = field(e, "playbackURI"), s = field(e, "startTime"), t = field(e, "endTime");
      if (!uri.isEmpty() && !s.isEmpty() && !t.isEmpty())
        out.add(new Clip(parseInstant(s), parseInstant(t), uri));
    }
    out.sort(Comparator.comparing(c -> c.start));
    return new SearchPage(
        out, "MORE".equalsIgnoreCase(field(d.getDocumentElement(), "responseStatusStrg")));
  }

  public String liveUri(Channel c, boolean substream) throws Exception {
    return rtsp("/Streaming/Channels/" + (c.number * 100 + (substream ? 2 : 1)), null);
  }

  public String playbackUri(Clip c) throws Exception {
    return playbackUri(c, null);
  }

  public String playbackUri(Clip c, Instant requestedStart) throws Exception {
    URI original = new URI(c.playbackUri.replace(" ", "%20"));
    if (original.getRawPath() == null || !original.getRawPath().startsWith("/"))
      throw new IOException("Invalid recorder playback address.");
    // The recorder may return a stale/other host. Keep the authenticated connection local to the
    // configured NVR.
    String auth =
        new URI("rtsp", user + ":" + password, host, rtspPort, "/", null, null).toASCIIString();
    String query = original.getRawQuery();
    if (requestedStart != null
        && requestedStart.isAfter(c.start)
        && requestedStart.isBefore(c.end)) {
      String timestamp =
          DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
              .withZone(recordingZone)
              .format(requestedStart);
      if (query != null && Pattern.compile("(?i)(^|&)starttime=").matcher(query).find()) {
        query = query.replaceFirst("(?i)(^|&)starttime=[^&]*", "$1starttime=" + timestamp);
      } else
        query = (query == null || query.isEmpty() ? "" : query + "&") + "starttime=" + timestamp;
    }
    return auth.substring(0, auth.length() - 1)
        + original.getRawPath()
        + (query == null ? "" : "?" + query);
  }

  private String rtsp(String path, String query) throws Exception {
    return new URI("rtsp", user + ":" + password, host, rtspPort, path, query, null)
        .toASCIIString();
  }

  private synchronized String request(String method, String path, String body) throws Exception {
    byte[] payload = body == null ? null : body.getBytes(StandardCharsets.UTF_8);
    for (int attempt = 0; attempt < 2; attempt++) {
      HttpURLConnection c = (HttpURLConnection) new URL("http", host, port, path).openConnection();
      c.setInstanceFollowRedirects(false);
      c.setConnectTimeout(6000);
      c.setReadTimeout(10000);
      c.setRequestMethod(method);
      c.setRequestProperty("Accept", "application/xml");
      if (challenge != null)
        c.setRequestProperty(
            "Authorization",
            digestHeader(
                    method, path, user, password, challenge, ++nonceCount, "" + UUID.randomUUID())
                .toString());
      try {
        if (payload != null) {
          c.setDoOutput(true);
          c.setRequestProperty("Content-Type", "application/xml; charset=UTF-8");
          try (OutputStream os = c.getOutputStream()) {
            os.write(payload);
          }
        }
        int code = c.getResponseCode();
        if (code == 401) {
          if (attempt == 1) throw new AuthException();
          challenge = parseChallenge(c.getHeaderField("WWW-Authenticate"));
          nonceCount = 0;
          continue;
        }
        if (code == 403) throw new AuthException();
        if (code < 200 || code >= 300)
          throw new IOException("Recorder returned HTTP " + code + ".");
        try (InputStream in = c.getInputStream();
            ByteArrayOutputStream b = new ByteArrayOutputStream()) {
          byte[] buf = new byte[8192];
          int n;
          while ((n = in.read(buf)) != -1) {
            if (b.size() + n > 4_000_000) throw new IOException("Recorder response is too large.");
            b.write(buf, 0, n);
          }
          return b.toString(StandardCharsets.UTF_8.name());
        }
      } finally {
        c.disconnect();
      }
    }
    throw new AuthException();
  }

  public static Map<String, String> parseChallenge(String raw) throws IOException {
    if (raw == null || !raw.regionMatches(true, 0, "Digest ", 0, 7))
      throw new IOException("Recorder requires unsupported authentication.");
    Map<String, String> out = new HashMap<>();
    Matcher m =
        Pattern.compile("([A-Za-z0-9_-]+)\\s*=\\s*(?:\"([^\"]*)\"|([^,\\s]+))")
            .matcher(raw.substring(7));
    while (m.find())
      out.put(m.group(1).toLowerCase(Locale.ROOT), m.group(2) == null ? m.group(3) : m.group(2));
    if (!out.containsKey("nonce") || !out.containsKey("realm"))
      throw new IOException("Invalid recorder authentication challenge.");
    return out;
  }

  public static String digestHeader(
      String method,
      String uri,
      String user,
      String password,
      Map<String, String> c,
      int count,
      String cnonce)
      throws Exception {
    String alg = c.getOrDefault("algorithm", "MD5"),
        hashAlg = alg.toUpperCase(Locale.ROOT).startsWith("SHA-256") ? "SHA-256" : "MD5";
    if (!Set.of("MD5", "MD5-SESS", "SHA-256", "SHA-256-SESS")
        .contains(alg.toUpperCase(Locale.ROOT)))
      throw new IOException("Unsupported recorder authentication algorithm.");
    String realm = c.get("realm"),
        nonce = c.get("nonce"),
        ha1 = hash(hashAlg, user + ":" + realm + ":" + password);
    if (alg.toUpperCase(Locale.ROOT).endsWith("-SESS"))
      ha1 = hash(hashAlg, ha1 + ":" + nonce + ":" + cnonce);
    String ha2 = hash(hashAlg, method + ":" + uri), nc = String.format(Locale.ROOT, "%08x", count);
    boolean qop = c.containsKey("qop");
    if (qop && !Arrays.asList(c.get("qop").replace(" ", "").split(",")).contains("auth"))
      throw new IOException("Unsupported recorder authentication mode.");
    String response =
        hash(hashAlg, ha1 + ":" + nonce + ":" + (qop ? nc + ":" + cnonce + ":auth:" : "") + ha2);
    String s =
        "Digest username=\""
            + quoted(user)
            + "\", realm=\""
            + quoted(realm)
            + "\", nonce=\""
            + quoted(nonce)
            + "\", uri=\""
            + quoted(uri)
            + "\", response=\""
            + response
            + "\", algorithm="
            + alg;
    if (qop) s += ", qop=auth, nc=" + nc + ", cnonce=\"" + quoted(cnonce) + "\"";
    if (c.containsKey("opaque")) s += ", opaque=\"" + quoted(c.get("opaque")) + "\"";
    return s;
  }

  private static String hash(String alg, String value) throws Exception {
    byte[] bytes = MessageDigest.getInstance(alg).digest(value.getBytes(StandardCharsets.UTF_8));
    StringBuilder s = new StringBuilder();
    for (byte b : bytes) s.append(String.format("%02x", b & 255));
    return s.toString();
  }

  private static String quoted(String s) {
    return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "").replace("\n", "");
  }

  public static Document xml(String text) throws Exception {
    if (text.toUpperCase(Locale.ROOT).contains("<!DOCTYPE")
        || text.toUpperCase(Locale.ROOT).contains("<!ENTITY"))
      throw new IOException("Invalid recorder XML.");
    DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
    f.setNamespaceAware(true);
    f.setExpandEntityReferences(false);
    return f.newDocumentBuilder().parse(new InputSource(new StringReader(text)));
  }

  public static List<Element> elements(Document d, String name) {
    List<Element> out = new ArrayList<>();
    NodeList all = d.getElementsByTagNameNS("*", name);
    for (int i = 0; i < all.getLength(); i++) out.add((Element) all.item(i));
    return out;
  }

  public static String field(Element e, String name) {
    if (name.equals(e.getLocalName())) return e.getTextContent().trim();
    NodeList n = e.getElementsByTagNameNS("*", name);
    return n.getLength() == 0 ? "" : n.item(0).getTextContent().trim();
  }

  public static int parseInt(String s, int fallback) {
    try {
      return Integer.parseInt(s);
    } catch (Exception e) {
      return fallback;
    }
  }

  public static Instant parseInstant(String s) {
    try {
      return Instant.parse(s);
    } catch (Exception e) {
      return OffsetDateTime.parse(s).toInstant();
    }
  }

  private static String escape(String s) {
    return s.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;");
  }
}
