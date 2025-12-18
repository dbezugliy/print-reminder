package com.ticketprinter.controller;

import com.ticketprinter.service.GenerateService;
import com.ticketprinter.service.PrintService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.io.File;
import java.util.Map;

@RestController
@RequestMapping("/api/tickets")
@CrossOrigin(origins = "*", allowedHeaders = "*")
public class TicketController {

    @Autowired
    private GenerateService generateService;

    @Autowired
    private PrintService printService;

    @PostMapping("/generate")
    public ResponseEntity<?> generateTicket(@RequestBody Map<String, String> payload) {
        try {
            String title = payload.get("title");
            String sender = payload.get("sender");
            int priority = Integer.parseInt(payload.getOrDefault("priority", "0"));
            
            generateService.createTicket(title, sender, priority, null, false);
            return ResponseEntity.ok().body(Map.of("message", "Ticket generated successfully"));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(e.getMessage());
        }
    }

    @GetMapping("/preview")
    @SuppressWarnings("null")
    public ResponseEntity<Resource> getPreview() {
        File file = new File("preview.png");
        if (file.exists()) {
            return ResponseEntity.ok()
                    .contentType(MediaType.IMAGE_PNG)
                    .body(new FileSystemResource(file));
        }
        return ResponseEntity.notFound().build();
    }

    @PostMapping("/print")
    public ResponseEntity<?> printTicket() {
        File imageFile = new File("preview.png");
        
        //call the service (printing)
        boolean success = printService.printTicket(imageFile);
        
        if (success) {
            return ResponseEntity.ok().body(Map.of("message", "Sent to printer"));
        } else {
            return ResponseEntity.internalServerError().body("Printer Error: Check backend console for details");
        }
    }
}