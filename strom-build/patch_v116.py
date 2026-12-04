from pathlib import Path
import sys
root=Path(sys.argv[1])

# BrowserActivity: supported VG pages always go through VgResolver instead of a captured player request.
p=root/'app/src/main/java/no/haavald/streamsaver/BrowserActivity.java'
s=p.read_text()
old='''    private void returnSelection(MediaHit h){
        String ref=!h.referer.isEmpty()?h.referer:pageUrl, ua=!h.userAgent.isEmpty()?h.userAgent:userAgent, cookie="";
        try{cookie=CookieManager.getInstance().getCookie(h.url);}catch(Throwable ignored){}
        Intent out=new Intent();
        out.putExtra("media_url",h.url);'''
new='''    private void returnSelection(MediaHit h){
        boolean vgPage = VgResolver.supports(pageUrl);
        String selectedUrl = vgPage ? pageUrl : h.url;
        String ref = vgPage ? pageUrl : (!h.referer.isEmpty()?h.referer:pageUrl);
        String ua=!h.userAgent.isEmpty()?h.userAgent:userAgent, cookie="";
        try{cookie=CookieManager.getInstance().getCookie(h.url);}catch(Throwable ignored){}
        Intent out=new Intent();
        out.putExtra("media_url",selectedUrl);'''
if old not in s:
    raise SystemExit("BrowserActivity target not found")
s=s.replace(old,new)
p.write_text(s)

# DownloadService: browser-captured VG media URL with a VG page Referer must re-resolve the page.
p=root/'app/src/main/java/no/haavald/streamsaver/DownloadService.java'
s=p.read_text()
old='''            String mediaUrl = inputUrl;
            String videoTitle = "";
            if (VgResolver.supports(inputUrl)) {
                updateText("Finner VG-video …", "Henter videoadressen fra VG.");
                VgResolver.Resolved resolved = VgResolver.resolve(inputUrl, best);
                mediaUrl = resolved.url;
                videoTitle = resolved.title;
            } else if (SbResolver.supports(inputUrl)) {'''
new='''            String mediaUrl = inputUrl;
            String videoTitle = "";
            String vgPage = vgResolverPage(inputUrl, requestContext);
            if (vgPage != null) {
                updateText("Finner VG-video …", "Henter den offentlige HLS-adressen fra VG.");
                VgResolver.Resolved resolved = VgResolver.resolve(vgPage, best);
                mediaUrl = resolved.url;
                videoTitle = resolved.title;
            } else if (SbResolver.supports(inputUrl)) {'''
if old not in s:
    raise SystemExit("DownloadService target not found")
s=s.replace(old,new)
p.write_text(s)

# Add testable VG page selection helper.
p=root/'app/src/main/java/no/haavald/streamsaver/DownloadService.java'
s=p.read_text()
marker='''    private void execute(String inputUrl, String tree, String requestedName, boolean best, long duration, StreamDownloader.RequestContext requestContext) {'''
helper='''    static String vgResolverPage(String inputUrl, StreamDownloader.RequestContext requestContext) {
        if (VgResolver.supports(inputUrl)) return inputUrl;
        if (requestContext != null && VgResolver.supports(requestContext.referer)) return requestContext.referer;
        return null;
    }

'''
if helper not in s:
    s=s.replace(marker,helper+marker)
p.write_text(s)

# Version
p=root/'app/build.gradle'
s=p.read_text().replace("versionCode 14","versionCode 15").replace("versionName '1.0.13'","versionName '1.0.14'")
p.write_text(s)

p=root/'app/src/main/java/no/haavald/streamsaver/MainActivity.java'
s=p.read_text().replace("StrømLagrer 1.0.13","StrømLagrer 1.0.14").replace("By Duppe · v1.0.13","By Duppe · v1.0.14")
p.write_text(s)

assert "By Duppe · v1.0.14" in p.read_text()
assert "String vgPage = vgResolverPage(inputUrl, requestContext)" in (root/'app/src/main/java/no/haavald/streamsaver/DownloadService.java').read_text()
assert "static String vgResolverPage" in (root/'app/src/main/java/no/haavald/streamsaver/DownloadService.java').read_text()
