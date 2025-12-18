package com.ticketprinter.service;

import com.github.anastaciocintra.escpos.EscPos;
import com.github.anastaciocintra.escpos.image.*;
import org.springframework.stereotype.Service;
import javax.imageio.ImageIO;
import javax.print.*;
//import java.awt.geom.AffineTransform;
//import java.awt.image.AffineTransformOp;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;

@Service
public class PrintService {

    public boolean printTicket(File imageFile) {
        if (!imageFile.exists()) return false;

        try {
            System.out.println("[INFO] Preparing RAW data for RONGTA...");

            //convert Image to ESC/POS Raw Bytes
            BufferedImage image = ImageIO.read(imageFile);
                //AffineTransform tx = AffineTransform.getRotateInstance(Math.PI, image.getWidth() / 2.0, image.getHeight() / 2.0);
                //AffineTransformOp op = new AffineTransformOp(tx, AffineTransformOp.TYPE_BILINEAR);
                //BufferedImage flippedImage = op.filter(image, null);
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            
            //use escpos-coffee to generate the bytes
            //send them to a memory stream instead of a network
            EscPos escpos = new EscPos(baos);
            Bitonal algorithm = new BitonalThreshold();
            EscPosImage escposImage = new EscPosImage(new CoffeeImageImpl(image), algorithm);
                //EscPosImage escposImage = new EscPosImage(new CoffeeImageImpl(flippedImage), algorithm);
            BitImageWrapper imageWrapper = new BitImageWrapper();
            
            escpos.write(imageWrapper, escposImage);
            escpos.feed(5);
            escpos.cut(EscPos.CutMode.FULL);
            escpos.close();

            byte[] rawBytes = baos.toByteArray();

            //find printer
            javax.print.PrintService printer = null;
            javax.print.PrintService[] services = PrintServiceLookup.lookupPrintServices(null, null);
            for (javax.print.PrintService service : services) {
                if (service.getName().equalsIgnoreCase("RONGTA")) {
                    printer = service;
                    break;
                }
            }

            if (printer == null) {
                System.err.println("[ERROR] Printer 'RONGTA' not found!");
                return false;
            }

            //send RAW bytes to the Windows Driver
            DocFlavor flavor = DocFlavor.BYTE_ARRAY.AUTOSENSE; // AUTOSENSE = "Don't touch this, just send it raw"
            Doc doc = new SimpleDoc(rawBytes, flavor, null);
            DocPrintJob job = printer.createPrintJob();
            
            System.out.println("[INFO] Sending RAW bytes to native printer...");
            job.print(doc, null);

            return true;

        } catch (Exception e) {
            e.printStackTrace();
            return false;
        }
    }
}