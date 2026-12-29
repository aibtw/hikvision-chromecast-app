package home.tv.cameras;

import static org.junit.Assert.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;
import org.junit.Test;

public class CameraOrderTest {
  private NvrClient.Channel channel(int number, Boolean online) {
    return new NvrClient.Channel(number, "Camera " + number, "H.265", online);
  }

  @Test
  public void visibleChannelsAreSortedWithoutMutatingDiscoveryData() {
    List<NvrClient.Channel> input = new ArrayList<>();
    for (int n : new int[] {11, 9, 1, 2, 4, 3, 5, 8, 10, 7, 6}) input.add(channel(n, true));
    List<Integer> numbers =
        CameraOrder.visible(input).stream().map(c -> c.number).collect(Collectors.toList());
    assertEquals(List.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11), numbers);
    assertEquals(11, input.get(0).number); // Ordering must not mutate recorder discovery data.
  }

  @Test
  public void switchingSkipsOfflineCamerasAndWrapsInBothDirections() {
    List<NvrClient.Channel> visible =
        CameraOrder.visible(
            List.of(channel(2, true), channel(4, false), channel(8, null), channel(7, true)));
    assertEquals(7, CameraOrder.adjacent(visible, 2, 1).number);
    assertEquals(2, CameraOrder.adjacent(visible, 8, 1).number);
    assertEquals(8, CameraOrder.adjacent(visible, 2, -1).number);
    assertEquals(2, CameraOrder.adjacent(visible, 999, 1).number);
  }

  @Test
  public void switchingHandlesEmptyAndSingleCameraLists() {
    assertNull(CameraOrder.adjacent(List.of(), 2, 1));
    assertEquals(2, CameraOrder.adjacent(List.of(channel(2, true)), 2, -1).number);
  }

  @Test
  public void savedLayoutSurvivesReloadAndUnknownChannelsFollowNumerically() throws Exception {
    Path file = Files.createTempFile("layout", ".csv");
    try {
      Files.write(file, "12, 4, 99, 3, 8".getBytes(StandardCharsets.US_ASCII));
      List<NvrClient.Channel> input = new ArrayList<>();
      for (int i = 13; i > 0; --i) input.add(channel(i, i != 4));
      List<NvrClient.Channel> list = CameraOrder.visible(input, CameraOrder.load(file));
      assertEquals(
          List.of(12, 3, 8, 1, 2, 5, 6, 7, 9, 10, 11, 13),
          list.stream().map(c -> c.number).collect(Collectors.toList()));
      assertEquals(3, CameraOrder.adjacent(list, 12, 1).number);
      assertEquals(13, CameraOrder.adjacent(list, 12, -1).number);
      assertEquals(10, CameraOrder.adjacent(list, 9, 1).number);
      assertEquals(12, CameraOrder.visible(input, CameraOrder.load(file)).get(0).number);
    } finally {
      Files.deleteIfExists(file);
    }
  }

  @Test
  public void missingResetAndInvalidPreferencesFallBackSafely() throws Exception {
    Path file = Files.createTempFile("layout", ".csv");
    try {
      for (String invalid :
          List.of(
              "",
              "3,3",
              "1,-2",
              "3,",
              "4,0",
              "2,x",
              "5,2147483648",
              "2," + " ".repeat(4096) + "3")) {
        Files.write(file, invalid.getBytes(StandardCharsets.US_ASCII));
        assertTrue(CameraOrder.load(file).isEmpty());
      }
    } finally {
      Files.deleteIfExists(file);
    }
    assertTrue(CameraOrder.load(file).isEmpty());
  }
}
