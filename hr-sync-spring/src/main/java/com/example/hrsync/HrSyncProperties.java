package com.example.hrsync;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "hr-sync")
public class HrSyncProperties {
    /** rest | view */
    private String source = "rest";
    /** our field -> source field (REST: dot path like "dept.name", view: column name) */
    private Map<String, String> fieldMap = new LinkedHashMap<>();
    /** status values meaning "employed"; empty = everybody in the list is active */
    private List<String> activeValues = new ArrayList<>();
    /** refuse to change anything when the source returns fewer than this share of known active employees */
    private double minRatio = 0.5;
    private boolean runOnce = false;
    private final Rest rest = new Rest();
    private final View view = new View();

    public static class Rest {
        private String url = "";
        /** dot path to the list in the response ("items", "data.list"); empty = the response is the list */
        private String root = "";
        /** dot path to the next-page URL if the API pages; empty = one page */
        private String next = "";
        private String token = "";
        private String username = "";
        private String password = "";
        /** API key sent as a query parameter (NACs whose REST API takes ?apiKey=...). Masked in logs/errors. */
        private String apiKey = "";
        private String apiKeyParam = "apiKey";
        /**
         * next = the response carries the next-page URL (hr-sync.rest.next; empty = one page)
         * page = numbered pages: ?page=1&pageSize=100, ?page=2... until a page has fewer than page-size rows
         */
        private String paging = "next";
        private String pageParam = "page";
        private String pageSizeParam = "pageSize";
        private int pageSize = 100;
        private int firstPage = 1;
        private int timeoutMs = 15000;
        private int maxPages = 200;
        public String getApiKey() { return apiKey; }
        public void setApiKey(String v) { apiKey = v; }
        public String getApiKeyParam() { return apiKeyParam; }
        public void setApiKeyParam(String v) { apiKeyParam = v; }
        public String getPaging() { return paging == null ? "next" : paging.trim().toLowerCase(); }
        public void setPaging(String v) { paging = v; }
        public String getPageParam() { return pageParam; }
        public void setPageParam(String v) { pageParam = v; }
        public String getPageSizeParam() { return pageSizeParam; }
        public void setPageSizeParam(String v) { pageSizeParam = v; }
        public int getPageSize() { return pageSize; }
        public void setPageSize(int v) { pageSize = v; }
        public int getFirstPage() { return firstPage; }
        public void setFirstPage(int v) { firstPage = v; }
        public String getUrl() { return url; }
        public void setUrl(String v) { url = v; }
        public String getRoot() { return root; }
        public void setRoot(String v) { root = v; }
        public String getNext() { return next; }
        public void setNext(String v) { next = v; }
        public String getToken() { return token; }
        public void setToken(String v) { token = v; }
        public String getUsername() { return username; }
        public void setUsername(String v) { username = v; }
        public String getPassword() { return password; }
        public void setPassword(String v) { password = v; }
        public int getTimeoutMs() { return timeoutMs; }
        public void setTimeoutMs(int v) { timeoutMs = v; }
        public int getMaxPages() { return maxPages; }
        public void setMaxPages(int v) { maxPages = v; }
    }

    public static class View {
        /** view name: VIEW or SCHEMA.VIEW */
        private String name = "";
        /** JDBC connection to the HR database (READ-ONLY account with SELECT on the view only) */
        private String url = "";
        private String username = "";
        private String password = "";
        private String driverClassName = "";
        private int queryTimeoutSeconds = 60;
        public String getName() { return name; }
        public void setName(String v) { name = v; }
        public String getUrl() { return url; }
        public void setUrl(String v) { url = v; }
        public String getUsername() { return username; }
        public void setUsername(String v) { username = v; }
        public String getPassword() { return password; }
        public void setPassword(String v) { password = v; }
        public String getDriverClassName() { return driverClassName; }
        public void setDriverClassName(String v) { driverClassName = v; }
        public int getQueryTimeoutSeconds() { return queryTimeoutSeconds; }
        public void setQueryTimeoutSeconds(int v) { queryTimeoutSeconds = v; }
    }

    public String getSource() { return source; }
    public void setSource(String v) { source = v; }
    public Map<String, String> getFieldMap() { return fieldMap; }
    public void setFieldMap(Map<String, String> v) { fieldMap = v; }
    public List<String> getActiveValues() { return activeValues; }
    public void setActiveValues(List<String> v) { activeValues = v; }
    public double getMinRatio() { return minRatio; }
    public void setMinRatio(double v) { minRatio = v; }
    public boolean isRunOnce() { return runOnce; }
    public void setRunOnce(boolean v) { runOnce = v; }
    public Rest getRest() { return rest; }
    public View getView() { return view; }
}
