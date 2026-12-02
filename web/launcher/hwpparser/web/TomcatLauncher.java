package hwpparser.web;

import java.io.File;

import org.apache.catalina.LifecycleException;
import org.apache.catalina.startup.Tomcat;

/**
 * 따로 설치한 톰캣이 없을 때 쓰는 실행기: 톰캣(tomcat-embed 9.0.83, 챗봇과 같은 버전)을 띄우고 WAR를 올린다.
 * WAR 안에는 들어가지 않는다(run_tomcat.bat이 lib/tomcat의 jar와 함께 실행).
 *
 * <pre>
 * java -cp "build/launcher;lib/tomcat/*" hwpparser.web.TomcatLauncher [포트] [war 경로] [톰캣 작업폴더]
 * </pre>
 */
public final class TomcatLauncher {

    public static void main(String[] args) throws LifecycleException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 18090;
        File war = new File(args.length > 1 ? args[1] : "build/hwp-parser.war").getAbsoluteFile();
        File base = new File(args.length > 2 ? args[2] : "build/tomcat").getAbsoluteFile();
        if (!war.isFile()) {
            System.err.println("WAR가 없습니다: " + war);
            System.exit(1);
        }
        File webapps = new File(base, "webapps");
        webapps.mkdirs();

        Tomcat tomcat = new Tomcat();
        tomcat.setBaseDir(base.getPath());
        tomcat.setPort(port);
        tomcat.getConnector();                       // 9.x: 이걸 불러야 HTTP 커넥터가 생긴다
        tomcat.getHost().setAppBase(webapps.getPath());
        tomcat.setAddDefaultWebXmlToWebapp(false);       // JSP는 안 쓰므로 톰캣 기본 web.xml(JSP·기본 서블릿)을 넣지 않는다
        tomcat.addWebapp("/hwp-parser", war.getPath());   // 외부 톰캣 webapps/hwp-parser.war 와 같은 주소
        tomcat.start();

        System.out.println();
        System.out.println("톰캣 시작됨");
        System.out.println("  " + org.apache.catalina.util.ServerInfo.getServerInfo() + " / WAR " + war.getName());
        System.out.println("  열기: http://localhost:" + port + "/hwp-parser/");
        System.out.println("  멈추기: 이 창에서 Ctrl+C");
        tomcat.getServer().await();
    }
}
