package com.example.sso;

import java.util.Map;

/** Renders the SSO user as a Nexacro XML dataset (dataset id: ds_user, one row). */
public final class NexacroXml {
    private static final String[] COLUMNS = {"id", "email", "name", "employeeId", "department", "title", "manager", "groups"};
    private static final String NS = "http://www.nexacroplatform.com/platform/dataset";

    private NexacroXml() {}

    public static String userDataset(Map<String, String> user) {
        StringBuilder sb = new StringBuilder(header(0, ""));
        sb.append("<Dataset id=\"ds_user\"><ColumnInfo>");
        for (String c : COLUMNS) sb.append("<Column id=\"").append(c).append("\" type=\"STRING\" size=\"256\"/>");
        sb.append("</ColumnInfo><Rows><Row>");
        for (String c : COLUMNS) {
            String v = user.get(c);
            sb.append("<Col id=\"").append(c).append("\">").append(esc(v == null ? "" : v)).append("</Col>");
        }
        sb.append("</Row></Rows></Dataset></Root>");
        return sb.toString();
    }

    /** Error reply (use a negative code so the Nexacro callback sees errorCode &lt; 0). */
    public static String error(int code, String message) {
        return header(code, message) + "</Root>";
    }

    private static String header(int code, String msg) {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?><Root xmlns=\"" + NS + "\"><Parameters>"
                + "<Parameter id=\"ErrorCode\" type=\"int\">" + code + "</Parameter>"
                + "<Parameter id=\"ErrorMsg\" type=\"string\">" + esc(msg) + "</Parameter></Parameters>";
    }

    static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
