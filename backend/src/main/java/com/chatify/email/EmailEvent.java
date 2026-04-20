package com.chatify.email;

import java.io.Serializable;
import java.util.Map;

public record EmailEvent(
        String to,
        String subject,
        String template,
        Map<String, String> variables
) implements Serializable {}
