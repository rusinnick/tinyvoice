package local.tinyvoice;

import java.io.File;

/** Fetches the newest models on a PC with the app's own downloader, without trying them out: Download <directory>. */
public class Download {
    public static void main(String[] args) throws Exception {
        File dir = new File(args[0]);
        dir.mkdirs();
        System.out.println(Models.update(dir, (asr, vad, lid, rename) -> rename.run()));
    }
}
