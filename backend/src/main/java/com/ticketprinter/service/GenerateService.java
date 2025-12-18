package com.ticketprinter.service;

import org.springframework.stereotype.Service;
import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.font.FontRenderContext;
import java.awt.font.LineBreakMeasurer;
import java.awt.font.TextAttribute;
import java.awt.font.TextLayout;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.text.AttributedCharacterIterator;
import java.text.AttributedString;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

@Service
public class GenerateService {

    private String getPriorityMarks(int priority) {
        return switch (priority) {
            case 1 -> "*";
            case 2 -> "* *";
            case 3 -> "* * *";
            default -> "";
        };
    }

    public String createTicket(String title, String sender, int priority, String formattedDate, boolean extraSpace) throws IOException, FontFormatException {
        int width = 576;
        BufferedImage image = new BufferedImage(width, 1500, BufferedImage.TYPE_INT_RGB);
        Graphics2D g2d = image.createGraphics();

        g2d.setColor(Color.WHITE);
        g2d.fillRect(0, 0, width, 1500);
        g2d.setColor(Color.BLACK);
        g2d.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        float fontSize = Math.max(24, 72 * (1 - (title.length() / 150f)));
        Font customFont;
        try {
            customFont = Font.createFont(Font.TRUETYPE_FONT, new File("../fonts/NickTitling.ttf")).deriveFont(fontSize);
        } catch (Exception e) {
            customFont = new Font("Serif", Font.BOLD, (int)fontSize);
        }

        int y = 10;
        
        // 1. Priority Marks
        String marks = getPriorityMarks(priority);
        if (!marks.isEmpty()) {
            y += 30;
            g2d.setFont(customFont.deriveFont(30f));
            FontMetrics fm = g2d.getFontMetrics();
            int marksX = (width - fm.stringWidth(marks)) / 2;
            g2d.drawString(marks, marksX, y);
        }

        // 2. Title
        y = drawWrappedText(g2d, title, customFont, 40, y, width - 80);

        // Horizontal Line
        y += 20;
        g2d.setStroke(new BasicStroke(8));
        g2d.drawLine(40, y, width - 40, y);
        y += 40;

        // 3. Sender
        if (sender != null && !sender.isEmpty()) {
            g2d.setFont(customFont.deriveFont(28f));
            FontMetrics fm = g2d.getFontMetrics();
            int x = (width - fm.stringWidth(sender)) / 2;
            g2d.drawString(sender, x, y);
            y += 20;
            g2d.drawLine(40, y, width - 40, y);
            y += 40;
        }

        // 4. Date and Time
        g2d.setFont(customFont.deriveFont(24f));
        FontMetrics dateFm = g2d.getFontMetrics();
        String dateStr = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd"));
        String timeStr = LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm"));
        g2d.drawString(dateStr, 40, y);
        int timeX = width - dateFm.stringWidth(timeStr) - 40;
        g2d.drawString(timeStr, timeX, y);
        g2d.dispose();
        
        BufferedImage finalImage = image.getSubimage(0, 0, width, y + 50);
        ImageIO.write(finalImage, "png", new File("preview.png"));
        
        return "preview.png";
    }

    private int drawWrappedText(Graphics2D g2d, String text, Font font, int x, int y, int width) {
        if (text == null || text.isEmpty()) return y;
        AttributedString as = new AttributedString(text);
        as.addAttribute(TextAttribute.FONT, font);
        AttributedCharacterIterator aci = as.getIterator();
        FontRenderContext frc = g2d.getFontRenderContext();
        LineBreakMeasurer lbm = new LineBreakMeasurer(aci, frc);
        while (lbm.getPosition() < text.length()) {
            TextLayout layout = lbm.nextLayout(width);
            y += layout.getAscent();
            layout.draw(g2d, x + (float)(width - layout.getBounds().getWidth()) / 2, y);
            y += layout.getDescent() + layout.getLeading();
        }
        return y;
    }
}