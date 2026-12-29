package home.tv.cameras;

import static org.junit.Assert.*;

import java.time.*;
import java.util.*;
import org.junit.Test;

public class NvrClientTest {
  @Test
  public void recorderLocalTimesWithLiteralZStayAlignedWithVideo() throws Exception {
    NvrClient n = new NvrClient("192.0.2.10", 80, 554, "viewer", "test", ZoneOffset.ofHours(3));
    Instant real = Instant.parse("2026-10-22T18:00:00Z");
    assertEquals(Instant.parse("2026-10-22T21:00:00Z"), n.wireInstant(real));
    assertEquals(real, n.fromWire(Instant.parse("2026-10-22T21:00:00Z")));
    NvrClient.Clip c =
        new NvrClient.Clip(
            real.minusSeconds(600),
            real.plusSeconds(600),
            "rtsp://old/Streaming/tracks/101?starttime=20261022T205000Z&endtime=20261022T211000Z");
    assertTrue(n.playbackUri(c, real).contains("starttime=20261022T210000Z"));
  }

  @Test(expected = java.io.IOException.class)
  public void recorderSearchFailureIsNotMisreportedAsEmptyArchive() throws Exception {
    NvrClient.parseSearch(
        "<CMSearchResult><responseStatus>false</responseStatus><responseStatusStrg>FAILED</responseStatusStrg></CMSearchResult>");
  }

  @Test
  public void quickReplayStartsAtRequestedTimeInsideRecording() throws Exception {
    NvrClient n = new NvrClient("192.0.2.10", 80, 554, "viewer", "test");
    NvrClient.Clip c =
        new NvrClient.Clip(
            Instant.parse("2026-10-22T10:00:00Z"),
            Instant.parse("2026-10-22T11:00:00Z"),
            "rtsp://old-host/Streaming/tracks/101?starttime=20261022T100000Z&endtime=20261022T110000Z&name=record");
    String uri = n.playbackUri(c, Instant.parse("2026-10-22T10:55:00Z"));
    assertTrue(uri.contains("starttime=20261022T105500Z"));
    assertTrue(uri.contains("endtime=20261022T110000Z&name=record"));
  }

  @Test
  public void digestMatchesRfc2617Example() throws Exception {
    Map<String, String> c =
        NvrClient.parseChallenge(
            "Digest realm=\"testrealm@host.com\", qop=\"auth,auth-int\","
                + " nonce=\"dcd98b7102dd2f0e8b11d0f600bfb0c093\","
                + " opaque=\"5ccc069c403ebaf9f0171e9517f40e41\"");
    String h =
        NvrClient.digestHeader(
            "GET", "/dir/index.html", "Mufasa", "Circle Of Life", c, 1, "0a4f113b");
    assertTrue(h.contains("response=\"6629fae49393a05397450978507c4ef1\""));
    assertTrue(h.contains("nc=00000001"));
    assertTrue(h.contains("qop=auth"));
  }

  @Test
  public void namespacedSearchPreservesEscapedPlaybackQueryAndPagination() throws Exception {
    String xml =
        "<CMSearchResult"
            + " xmlns=\"http://www.hikvision.com/ver20/XMLSchema\"><responseStatusStrg>MORE</responseStatusStrg><matchList><searchMatchItem><timeSpan><startTime>2026-10-22T10:00:00Z</startTime><endTime>2026-10-22T10:30:00Z</endTime></timeSpan><mediaSegmentDescriptor><playbackURI>rtsp://192.0.2.20/Streaming/tracks/101?starttime=20261022T100000Z&amp;endtime=20261022T103000Z</playbackURI></mediaSegmentDescriptor></searchMatchItem></matchList></CMSearchResult>";
    NvrClient.SearchPage p = NvrClient.parseSearch(xml);
    assertEquals(1, p.clips.size());
    assertTrue(p.more);
    assertTrue(p.clips.get(0).playbackUri.contains("&endtime="));
    assertEquals(Instant.parse("2026-10-22T10:00:00Z"), p.clips.get(0).start);
  }

  @Test
  public void emptyRecordingSearchIsNotAnError() throws Exception {
    NvrClient.SearchPage p =
        NvrClient.parseSearch(
            "<CMSearchResult><responseStatusStrg>NO"
                + " MATCHES</responseStatusStrg><matchList/></CMSearchResult>");
    assertTrue(p.clips.isEmpty());
    assertFalse(p.more);
  }

  @Test
  public void recordingPlaybackIsPinnedToConfiguredNvrAndEscapesPassword() throws Exception {
    NvrClient n = new NvrClient("192.0.2.10", 80, 554, "viewer", "p@ss word#?");
    String uri =
        n.playbackUri(
            new NvrClient.Clip(
                Instant.EPOCH,
                Instant.EPOCH,
                "rtsp://another-host/Streaming/tracks/101?starttime=abc&endtime=def"));
    java.net.URI parsed = new java.net.URI(uri);
    assertEquals("192.0.2.10", parsed.getHost());
    assertEquals("viewer:p@ss word#?", parsed.getUserInfo());
    assertEquals("starttime=abc&endtime=def", parsed.getRawQuery());
  }

  @Test
  public void substreamUsesSecondStreamOfSameCamera() throws Exception {
    NvrClient n = new NvrClient("192.0.2.10", 80, 554, "viewer", "test");
    assertTrue(
        n.liveUri(new NvrClient.Channel(7, "Entrance", "H.265", true), true)
            .endsWith("/Streaming/Channels/702"));
    assertTrue(
        n.liveUri(new NvrClient.Channel(7, "Entrance", "H.265", true), false)
            .endsWith("/Streaming/Channels/701"));
  }

  @Test
  public void localDayBoundariesProduceCorrectUtcSearch() {
    ZoneId z = ZoneOffset.ofHours(3);
    Instant start = LocalDate.of(2026, 10, 22).atStartOfDay(z).toInstant();
    Instant end = LocalDate.of(2026, 10, 23).atStartOfDay(z).toInstant();
    String xml = NvrClient.searchXml(3, start, end, "id", 40);
    assertTrue(xml.contains("<trackID>301</trackID>"));
    assertTrue(xml.contains("2026-10-21T21:00:00Z"));
    assertTrue(xml.contains("2026-10-22T21:00:00Z"));
    assertTrue(xml.contains("<searchResultPostion>40</searchResultPostion>"));
  }

  @Test(expected = java.io.IOException.class)
  public void externalXmlEntitiesAreRejected() throws Exception {
    NvrClient.xml("<!DOCTYPE x [<!ENTITY secret SYSTEM 'file:///etc/passwd'>]><x>&secret;</x>");
  }
}
