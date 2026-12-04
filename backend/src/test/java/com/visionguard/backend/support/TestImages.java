package com.visionguard.backend.support;

import org.springframework.mock.web.MockMultipartFile;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;

public final class TestImages {
    private TestImages() { }

    public static MockMultipartFile image(String format) throws IOException {
        var output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB), format, output);
        return new MockMultipartFile("image", "box." + format,
                format.equals("png") ? "image/png" : "image/jpeg", output.toByteArray());
    }
}
