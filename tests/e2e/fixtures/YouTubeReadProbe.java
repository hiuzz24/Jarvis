package dev.jarvis.agent.tools;

import com.microsoft.playwright.*;
import com.microsoft.playwright.options.*;
import java.util.Map;

public final class YouTubeReadProbe {
    public static void main(String[] args) throws Exception {
        try(var proxy=new PublicBrowserProxy();
            var playwright=Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD","1")));
            var browser=playwright.chromium().launch(new BrowserType.LaunchOptions().setChannel("msedge")
                .setHeadless(true).setProxy(new Proxy(proxy.url()).setBypass("<-loopback>")));
            var context=browser.newContext(new Browser.NewContextOptions().setServiceWorkers(ServiceWorkerPolicy.BLOCK))) {
            context.route("**/*", route -> {
                String host=java.net.URI.create(route.request().url()).getHost();
                if(host!=null && (host.equals("www.youtube.com") || host.endsWith(".ytimg.com") || host.endsWith(".googlevideo.com"))) route.resume();
                else route.abort();
            });
            var page=context.newPage();
            var field=YouTubeEntities.class.getDeclaredField("EXTRACT");
            field.setAccessible(true);
            String script=(String)field.get(null);
            var response=page.navigate("https://www.youtube.com/channel/UCc_gMV4N9vJtpy7GcMUHaVw/search?query=Garry%27s+Mod",
                new Page.NavigateOptions().setWaitUntil(WaitUntilState.DOMCONTENTLOADED).setTimeout(14000));
            System.out.println("HTTP "+response.status());
            for(int index=0;index<3;index++) {
                if(index>0) page.waitForTimeout(1200);
                Object extracted=page.evaluate(script);
                Object paths=page.evaluate("""
                    () => {
                      const found=[];
                      const scan=(o,p='',d=0)=>{
                        if(!o||typeof o!=='object'||d>30||found.length>16)return;
                        for(const[k,v]of Object.entries(o)){
                          if(/videoRenderer|gridVideoRenderer|richItemRenderer|messageRenderer|tabRenderer|expandableTabRenderer/.test(k))found.push(p+'.'+k);
                          scan(v,p+'.'+k,d+1);
                        }
                      };
                      scan(window.ytInitialData?.contents);
                      return found;
                    }
                    """);
                System.out.println(dev.jarvis.shared.protocol.AgentProtocol.mapper().writeValueAsString(
                    Map.of("sample",index,"extracted",extracted,"rendererPaths",paths)));
            }
        }
    }
}
