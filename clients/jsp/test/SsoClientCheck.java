import com.example.sso.NexacroXml;
import com.example.sso.SsoClient;
import java.io.IOException;
import java.util.Map;

/** Interop check against a running SSO server: java SsoClientCheck <baseUrl> <secret> <ticket> */
public class SsoClientCheck {
    public static void main(String[] a) throws Exception {
        SsoClient ok = new SsoClient(a[0], a[1], 5000);
        Map<String, String> u = ok.verify(a[2]);
        System.out.println("user=" + u.get("email") + "|" + u.get("name") + "|" + u.get("department") + "|" + u.get("groups"));
        System.out.println("reuse=" + ok.verify(a[2]));
        try {
            new SsoClient(a[0], "wrong", 5000).verify(a[2]);
            System.out.println("wrongSecret=accepted");
        } catch (IOException e) {
            System.out.println("wrongSecret=rejected");
        }
        System.out.println("login=" + ok.loginUrl("http://localhost:8080/app?a=1&b=2"));
        System.out.println("xml=" + NexacroXml.userDataset(u));
    }
}
