package fr.epita.s.soyer.itadaki.service;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.stereotype.Component;
import org.springframework.http.HttpStatus;

@Component
public class PhotoValidator {
    private static final long MAX_BYTES=8L*1024*1024;
    public record Photo(byte[] bytes, String mimeType) {}
    public Photo read(MultipartFile file) {
        if (file.isEmpty()) throw bad("Choisissez une photo de votre assiette.");
        if (file.getSize()>MAX_BYTES) throw new AppException(HttpStatus.PAYLOAD_TOO_LARGE,"La photo dépasse 8 Mo.");
        try {
            byte[] bytes=file.getBytes();
            try (var input=ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
                var readers=ImageIO.getImageReaders(input);
                if (!readers.hasNext()) throw bad("Le fichier n'est pas une image JPEG ou PNG valide.");
                var reader=readers.next();
                try {
                    String format=reader.getFormatName().toLowerCase(java.util.Locale.ROOT);
                    if (!format.equals("jpeg") && !format.equals("png")) throw bad("Seuls les formats JPEG et PNG sont acceptés.");
                    reader.setInput(input);
                    long pixels=(long)reader.getWidth(0)*reader.getHeight(0);
                    if (pixels>20_000_000) throw bad("La photo est trop grande. Réduisez-la à 20 mégapixels maximum.");
                    if (reader.read(0)==null) throw bad("L'image ne peut pas être décodée.");
                    return new Photo(bytes,format.equals("jpeg") ? "image/jpeg" : "image/png");
                } finally { reader.dispose(); }
            }
        } catch (IOException | IllegalArgumentException e) {
            throw bad("Impossible de lire l'image. Choisissez un fichier JPEG ou PNG valide.");
        }
    }
    private AppException bad(String message) { return new AppException(HttpStatus.BAD_REQUEST,message); }
}
