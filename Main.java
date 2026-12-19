import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;

public class Main extends Application {

    static Label lbStatus;
    static ProgressBar progressBar;
    static ImageView preview;

    @Override
    public void start(Stage stage) {
        lbStatus = new Label();
        progressBar = new ProgressBar();
        preview = new ImageView();

        TextField tfUrl = new TextField();
        tfUrl.setPromptText("Ссылка на картинку или на страницу с картинкой");

        TextField tfFolder = new TextField("C:/Pictures");
        tfFolder.setPromptText("Папка для сохранения");

        TextField tfSelector = new TextField();
        tfSelector.setPromptText("CSS-селектор картинки (необязательно, например .photo img)");

        lbStatus.setVisible(false);
        progressBar.setVisible(false);
        progressBar.setMaxWidth(Double.MAX_VALUE);

        preview.setFitWidth(300);
        preview.setFitHeight(220);
        preview.setPreserveRatio(true);

        Button btnDownload = new Button("Скачать");
        btnDownload.setOnAction(event -> new ImageDownloader(
                tfUrl.getText().trim(),
                tfFolder.getText().trim(),
                tfSelector.getText().trim()).start());

        VBox root = new VBox(10, tfUrl, tfFolder, tfSelector, btnDownload, lbStatus, progressBar, preview);
        root.setStyle("-fx-padding: 15;");

        stage.setScene(new Scene(root, 500, 520));
        stage.setTitle("Скачивание картинок");
        stage.show();
    }

    public static void main(String[] args) {
        launch(args);
    }

    static class ImageDownloader extends Thread {
        private static final String UA =
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                        + "(KHTML, like Gecko) Chrome/120.0 Safari/537.36";

        private final String url;
        private final String folder;
        private final String selector;

        ImageDownloader(String url, String folder, String selector) {
            this.url = url;
            this.folder = folder;
            this.selector = selector;
            setDaemon(true);
        }

        @Override
        public void run() {
            Platform.runLater(() -> {
                lbStatus.setText("Подождите, идет скачивание...");
                lbStatus.setVisible(true);
                progressBar.setProgress(ProgressIndicator.INDETERMINATE_PROGRESS);
                progressBar.setVisible(true);
            });

            String result;
            File saved = null;
            try {
                if (url.isEmpty()) {
                    throw new IOException("Вставьте ссылку");
                }
                String imgUrl = isDirectImage(url) ? url : findImageOnPage();
                System.out.println("IMG: " + imgUrl);

                saved = download(imgUrl);
                result = "Готово: " + saved.getAbsolutePath();
            } catch (Exception ex) {
                ex.printStackTrace();
                result = "Ошибка: " + ex.getMessage();
            }

            final String text = result;
            final File file = saved;
            Platform.runLater(() -> {
                progressBar.setVisible(false);
                lbStatus.setText(text);
                if (file != null) {
                    preview.setImage(new Image(file.toURI().toString()));
                }
            });
        }

        // ссылка сразу на файл картинки?
        private static boolean isDirectImage(String u) {
            String path = u.toLowerCase();
            int q = path.indexOf('?');
            if (q >= 0) path = path.substring(0, q);
            return path.matches(".*\\.(jpg|jpeg|png|gif|webp|bmp)$");
        }

        // ищем картинку на странице
        private String findImageOnPage() throws IOException {
            Document doc = Jsoup.connect(url).userAgent(UA).timeout(15000).get();

            if (!selector.isEmpty()) {
                Element el = doc.selectFirst(selector);
                if (el == null) {
                    throw new IOException("Не найден элемент по селектору: " + selector);
                }
                return srcOf(el);
            }

            // автопоиск: сначала og:image, потом первая картинка
            Element og = doc.selectFirst("meta[property=og:image]");
            if (og != null && !og.absUrl("content").isEmpty()) {
                return og.absUrl("content");
            }
            Element img = doc.selectFirst("img[src]");
            if (img != null) {
                return srcOf(img);
            }
            throw new IOException("На странице не найдено картинок");
        }

        private static String srcOf(Element el) throws IOException {
            String s = el.absUrl("src");
            if (s.isEmpty()) s = el.absUrl("data-src");
            if (s.isEmpty()) s = el.absUrl("href");
            if (s.isEmpty()) throw new IOException("У элемента нет ссылки на картинку");
            return s;
        }

        private File download(String imgUrl) throws IOException {
            HttpURLConnection conn = (HttpURLConnection) new URL(imgUrl).openConnection();
            conn.setRequestProperty("User-Agent", UA);
            conn.setRequestProperty("Referer", url);
            conn.setInstanceFollowRedirects(true);
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(30000);

            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("Сервер вернул код " + code);
            }
            String type = conn.getContentType();
            if (type != null && !type.toLowerCase().startsWith("image/")) {
                throw new IOException("По ссылке не картинка (" + type + ")");
            }

            File dir = new File(folder.isEmpty() ? "." : folder);
            dir.mkdirs();
            File out = uniqueFile(dir, fileNameFrom(imgUrl, type));
            long total = conn.getContentLengthLong();

            try (InputStream in = new BufferedInputStream(conn.getInputStream());
                 OutputStream fout = new FileOutputStream(out)) {
                byte[] data = new byte[8192];
                long done = 0;
                int count;
                while ((count = in.read(data)) != -1) {
                    fout.write(data, 0, count);
                    done += count;
                    if (total > 0) {
                        final double p = (double) done / total;
                        Platform.runLater(() -> progressBar.setProgress(p));
                    }
                }
            } finally {
                conn.disconnect();
            }
            return out;
        }

        private static String fileNameFrom(String imgUrl, String contentType) throws IOException {
            String path = new URL(imgUrl).getPath();
            String name = path.substring(path.lastIndexOf('/') + 1);
            name = name.replaceAll("[\\\\/:*?\"<>|]", "_");
            if (name.isEmpty()) name = "image";
            if (!name.matches(".*\\.[A-Za-z0-9]{3,4}$")) {
                String ext = ".jpg";
                if (contentType != null) {
                    String ct = contentType.toLowerCase();
                    if (ct.contains("png")) ext = ".png";
                    else if (ct.contains("gif")) ext = ".gif";
                    else if (ct.contains("webp")) ext = ".webp";
                }
                name += ext;
            }
            return name;
        }
// не затираем существующие файлы: name.jpg -> name(1).jpg
private static File uniqueFile(File dir, String name) {
    File f = new File(dir, name);
    int i = 1;
    int dot = name.lastIndexOf('.');
    String base = dot > 0 ? name.substring(0, dot) : name;
    String ext = dot > 0 ? name.substring(dot) : "";
    while (f.exists()) {
        f = new File(dir, base + "(" + i++ + ")" + ext);
    }
    return f;
}
    }
}