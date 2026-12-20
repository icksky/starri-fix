import com.android.apksig.ApkSigner;
import com.android.apksig.ApkVerifier;
import java.io.File;
import java.io.FileInputStream;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class SignApk {
    public static void main(String[] args) throws Exception {
        File inApk = new File(args[0]);
        File outApk = new File(args[1]);
        File ksFile = new File(args[2]);
        char[] pass = args[3].toCharArray();
        String alias = args[4];

        KeyStore ks = KeyStore.getInstance("PKCS12");
        try (FileInputStream fis = new FileInputStream(ksFile)) {
            ks.load(fis, pass);
        }
        PrivateKey key = (PrivateKey) ks.getKey(alias, pass);
        java.security.cert.Certificate[] chain = ks.getCertificateChain(alias);
        List<X509Certificate> certs = new ArrayList<>();
        for (java.security.cert.Certificate c : chain) {
            certs.add((X509Certificate) c);
        }

        ApkSigner.SignerConfig cfg = new ApkSigner.SignerConfig.Builder("starrifix", key, certs).build();
        ApkSigner signer = new ApkSigner.Builder(Collections.singletonList(cfg))
                .setInputApk(inApk)
                .setOutputApk(outApk)
                .setV1SigningEnabled(true)
                .setV2SigningEnabled(true)
                .setV3SigningEnabled(true)
                .build();
        signer.sign();

        ApkVerifier.Result vr = new ApkVerifier.Builder(outApk).build().verify();
        System.out.println("Verified: " + vr.isVerified()
                + " (v1=" + vr.isVerifiedUsingV1Scheme()
                + ", v2=" + vr.isVerifiedUsingV2Scheme()
                + ", v3=" + vr.isVerifiedUsingV3Scheme() + ")");
        if (!vr.isVerified()) {
            throw new RuntimeException("APK verification failed: " + vr.getErrors());
        }
    }
}
