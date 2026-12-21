package sibms;

import com.sun.net.httpserver.HttpServer;
import java.net.BindException;
import java.net.InetSocketAddress;
import java.sql.SQLException;
import java.util.concurrent.Executors;

public final class Main {
    private Main() {}

    public static void main(String[] args) {
        System.out.println("==================================================");
        System.out.println("   Student ID Benefits Management System (Java)   ");
        System.out.println("==================================================");

        StaticFiles site = new StaticFiles();
        if (!site.exists()) {
            System.err.println("ERROR: website folder not found: " + site.root());
            System.err.println("Run the program from the project folder (the one containing 'public').");
            System.exit(1);
        }

        Db db = new Db();
        try {
            System.out.println("Connecting to PostgreSQL at " + Config.DB_HOST + ":" + Config.DB_PORT
                + " (database '" + Config.DB_NAME + "', user '" + Config.DB_USER + "') ...");
            db.init();
            System.out.println("Database ready.");
        } catch (SQLException e) {
            printDbHelp(e);
            System.exit(1);
        }

        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(Config.PORT), 0);
            server.createContext("/api", new Api(db, new Auth())::handle);
            server.createContext("/", site);
            server.setExecutor(Executors.newFixedThreadPool(16));
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                server.stop(1);
                db.close();
            }));
            server.start();
            System.out.println();
            String url = "http://localhost:" + Config.PORT;
            System.out.println("Server started! Open in your browser:  " + url);
            System.out.println();
            System.out.println("Website folder     : " + site.root());
            System.out.println("Student Login      : " + url + "/student-login.html");
            System.out.println("Student Register   : " + url + "/student-register.html");
            System.out.println("Forgot Password    : " + url + "/forgot-password.html");
            System.out.println("Coordinator Login  : " + url + "/admin-login.html");
            System.out.println("Browse Benefits    : " + url + "/benefits.html");
            System.out.println();
            System.out.println("Default Logins:");
            System.out.println("  * Student     : student / 123");
            System.out.println("  * Coordinator : admin   / 123");
            System.out.println();
            System.out.println("Press Ctrl+C to stop.");
        } catch (BindException e) {
            System.err.println("ERROR: port " + Config.PORT + " is already in use.");
            System.err.println("Close the other program, or set server.port in config.properties.");
            System.exit(1);
        } catch (Exception e) {
            e.printStackTrace();
            System.exit(1);
        }
    }

    private static void printDbHelp(SQLException e) {
        System.err.println();
        System.err.println("ERROR: could not set up the PostgreSQL database.");
        System.err.println("Reason: " + e.getMessage());
        System.err.println();
        String state = e.getSQLState() == null ? "" : e.getSQLState();
        if (state.equals("28P01") || state.equals("28000")) {
            System.err.println("-> The PostgreSQL username/password is wrong.");
            System.err.println("   Edit db.user / db.password in config.properties.");
        } else if (state.startsWith("08")) {
            System.err.println("-> PostgreSQL is not running, or host/port is wrong (" + Config.DB_HOST + ":"
                + Config.DB_PORT + ").");
            System.err.println("   Start the PostgreSQL service and try again.");
        } else {
            System.err.println("-> Check the settings in config.properties and that PostgreSQL is running.");
        }
    }
}
