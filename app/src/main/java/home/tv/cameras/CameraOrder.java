package home.tv.cameras;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Visible-channel sorting and wraparound navigation. */
public final class CameraOrder {
  private CameraOrder() {}

  public static List<NvrClient.Channel> visible(List<NvrClient.Channel> channels) {
    return visible(channels, Map.of());
  }

  /** A private, optional preference. A damaged preference must never block login or video. */
  public static Map<Integer, Integer> load(Path file) {
    try {
      if (!Files.isRegularFile(file) || Files.size(file) > 4096) return Map.of();
      String raw = new String(Files.readAllBytes(file), StandardCharsets.US_ASCII).trim();
      if (raw.isEmpty()) return Map.of();
      Map<Integer, Integer> ranks = new HashMap<>();
      for (String value : raw.split(",", -1)) {
        String id = value.trim();
        if (!id.matches("[1-9][0-9]{0,9}")) return Map.of();
        if (ranks.put(Integer.parseInt(id), ranks.size()) != null) return Map.of();
      }
      return Map.copyOf(ranks);
    } catch (IOException | NumberFormatException e) {
      return Map.of();
    }
  }

  public static List<NvrClient.Channel> visible(
      List<NvrClient.Channel> channels, Map<Integer, Integer> ranks) {
    List<NvrClient.Channel> out = new ArrayList<>();
    for (NvrClient.Channel c : channels) if (!Boolean.FALSE.equals(c.online)) out.add(c);
    out.sort(
        Comparator.comparingInt(
                (NvrClient.Channel c) -> ranks.getOrDefault(c.number, Integer.MAX_VALUE))
            .thenComparingInt(c -> c.number));
    return out;
  }

  public static NvrClient.Channel adjacent(List<NvrClient.Channel> visible, int current, int step) {
    if (visible.isEmpty()) return null;
    for (int i = 0; i < visible.size(); i++) {
      if (visible.get(i).number == current)
        return visible.get(Math.floorMod(i + step, visible.size()));
    }
    return visible.get(0);
  }
}
