package local.tinyvoice;

import java.io.File;

/**
 * Fetches the newest files on a PC with the app's own downloader, without trying them out:
 * Download <directory> <speech-file>, e.g. Download build/models ja.tzf
 */
public class Download {
    /** tinyasr_version() of the library built from the pinned commit (see tinyasr.h). */
    static final int LIBRARY = 10;

    public static void main(String[] args) throws Exception {
        File dir = new File(args[0]);
        dir.mkdirs();
        System.out.println(Models.update(dir, args[1], LIBRARY, (speech, asr, vad, lid, rename) -> rename.run()));
    }
}
