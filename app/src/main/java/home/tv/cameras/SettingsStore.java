package home.tv.cameras;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import org.json.JSONObject;

/** Recorder credentials live in app-private storage, encrypted by Android Keystore. */
public final class SettingsStore {
  private static final String ALIAS = "camera-tv-recorder";
  private final Context context;

  public SettingsStore(Context c) {
    context = c;
  }

  private SecretKey key() throws Exception {
    KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
    ks.load(null);
    if (!ks.containsAlias(ALIAS)) {
      KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
      g.init(
          new KeyGenParameterSpec.Builder(
                  ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
              .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
              .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
              .build());
      g.generateKey();
    }
    return ((KeyStore.SecretKeyEntry) ks.getEntry(ALIAS, null)).getSecretKey();
  }

  public void save(JSONObject config) throws Exception {
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.ENCRYPT_MODE, key());
    JSONObject enc =
        new JSONObject()
            .put("iv", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP))
            .put(
                "data",
                Base64.encodeToString(
                    cipher.doFinal(config.toString().getBytes(StandardCharsets.UTF_8)),
                    Base64.NO_WRAP));
    File tmp = new File(context.getFilesDir(), "recorder.tmp"),
        target = new File(context.getFilesDir(), "recorder.enc");
    try (FileOutputStream out = new FileOutputStream(tmp)) {
      out.write(enc.toString().getBytes(StandardCharsets.UTF_8));
      out.getFD().sync();
    }
    if (!tmp.renameTo(target)) throw new IOException("Unable to save recorder settings.");
  }

  public JSONObject load() throws Exception {
    File incoming = new File(context.getFilesDir(), "setup.json");
    if (incoming.exists()) {
      JSONObject config = new JSONObject(read(incoming));
      save(config);
      if (!incoming.delete()) throw new IOException("Unable to remove imported setup.");
      return config;
    }
    File file = new File(context.getFilesDir(), "recorder.enc");
    if (!file.exists()) return null;
    JSONObject enc = new JSONObject(read(file));
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(
        Cipher.DECRYPT_MODE,
        key(),
        new GCMParameterSpec(128, Base64.decode(enc.getString("iv"), Base64.NO_WRAP)));
    return new JSONObject(
        new String(
            cipher.doFinal(Base64.decode(enc.getString("data"), Base64.NO_WRAP)),
            StandardCharsets.UTF_8));
  }

  private static String read(File f) throws IOException {
    try (FileInputStream in = new FileInputStream(f);
        ByteArrayOutputStream b = new ByteArrayOutputStream()) {
      byte[] buffer = new byte[4096];
      int n;
      while ((n = in.read(buffer)) != -1) {
        if (b.size() + n > 65536) throw new IOException("Invalid saved setup.");
        b.write(buffer, 0, n);
      }
      return b.toString(StandardCharsets.UTF_8.name());
    }
  }
}
