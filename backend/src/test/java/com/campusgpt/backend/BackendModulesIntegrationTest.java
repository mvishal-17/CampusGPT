package com.campusgpt.backend;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.campusgpt.backend.entity.User;
import com.campusgpt.backend.repository.ChatRepository;
import com.campusgpt.backend.repository.DocumentRepository;
import com.campusgpt.backend.repository.SubjectRepository;
import com.campusgpt.backend.repository.UserRepository;
import com.campusgpt.backend.security.JwtService;
import com.campusgpt.backend.service.DocumentService;
import com.campusgpt.backend.service.MessageService;

@SpringBootTest
@AutoConfigureMockMvc
class BackendModulesIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private SubjectRepository subjectRepository;

    @Autowired
    private DocumentRepository documentRepository;

    @Autowired
    private ChatRepository chatRepository;

    @Autowired
    private DocumentService documentService;

    @Autowired
    private MessageService messageService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtService jwtService;

    private final List<User> testUsers = new ArrayList<>();

    @Test
    void authenticatedUserCanUseModulesAndCannotAccessAnotherUsersResources() throws Exception {
        String email = "integration-" + UUID.randomUUID() + "@example.com";
        String password = "test-password-123";
        mockMvc.perform(post("/api/users/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Integration User","email":"%s","password":"%s"}
                                """.formatted(email, password)))
                .andExpect(status().isCreated())
                .andReturn();
        User owner = userRepository.findByEmail(email).orElseThrow();
        testUsers.add(owner);
        String token = login(email, password);
        String authorization = "Bearer " + token;

        mockMvc.perform(get("/api/users/me").header("Authorization", authorization))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
        mockMvc.perform(get("/api/users/me/account").header("Authorization", authorization))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(owner.getId()));
        mockMvc.perform(put("/api/users/me")
                        .header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Updated Integration User","email":"%s"}
                                """.formatted(email)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Updated Integration User"));

        User other = createUser("other-" + UUID.randomUUID() + "@example.com");
        testUsers.add(other);
        String otherAuthorization = "Bearer " + jwtService.generateToken(other.getEmail());

        MvcResult subjectResult = mockMvc.perform(post("/api/subjects")
                        .header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Biology","description":"Class notes"}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        long subjectId = id(subjectResult);
        mockMvc.perform(put("/api/subjects/" + subjectId)
                        .header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"Biology 101","description":"Updated notes"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Biology 101"));
        mockMvc.perform(get("/api/subjects").header("Authorization", authorization))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("Biology 101"));
        mockMvc.perform(get("/api/subjects/" + subjectId).header("Authorization", otherAuthorization))
                .andExpect(status().isNotFound());

        MockMultipartFile pdf = new MockMultipartFile(
                "file", "biology.pdf", MediaType.APPLICATION_PDF_VALUE,
                "%PDF-1.7\nintegration test".getBytes(StandardCharsets.US_ASCII));
        MvcResult documentResult = mockMvc.perform(multipart("/api/documents")
                        .file(pdf)
                        .param("subjectId", Long.toString(subjectId))
                        .header("Authorization", authorization))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fileName").value("biology.pdf"))
                .andReturn();
        long documentId = id(documentResult);
        mockMvc.perform(get("/api/documents").header("Authorization", authorization))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(documentId));
        mockMvc.perform(get("/api/documents/" + documentId).header("Authorization", authorization))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subjectName").value("Biology 101"));
        mockMvc.perform(get("/api/documents/" + documentId + "/download")
                        .header("Authorization", authorization))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(content().bytes("%PDF-1.7\nintegration test".getBytes(StandardCharsets.US_ASCII)));
        mockMvc.perform(get("/api/documents/" + documentId).header("Authorization", otherAuthorization))
                .andExpect(status().isNotFound());

        MvcResult chatResult = mockMvc.perform(post("/api/chats")
                        .header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Biology questions"}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        long chatId = id(chatResult);
        mockMvc.perform(get("/api/chats").header("Authorization", authorization))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(chatId));
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch(
                        "/api/chats/" + chatId)
                        .header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"title":"Updated biology questions"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Updated biology questions"));
        mockMvc.perform(post("/api/chats/" + chatId + "/messages")
                        .header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"role":"ASSISTANT","content":"Caller-supplied assistant text"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("USER"));
        messageService.saveAssistantMessage(email, chatId, "Trusted backend assistant reply");
        mockMvc.perform(get("/api/chats/" + chatId + "/messages")
                        .header("Authorization", authorization))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].role").value("USER"))
                .andExpect(jsonPath("$[1].role").value("ASSISTANT"));
        mockMvc.perform(get("/api/chats/" + chatId).header("Authorization", otherAuthorization))
                .andExpect(status().isNotFound());

        mockMvc.perform(put("/api/users/me/password")
                        .header("Authorization", authorization)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"currentPassword":"%s","newPassword":"new-password-123"}
                                """.formatted(password)))
                .andExpect(status().isNoContent());
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"new-password-123"}
                                """.formatted(email)))
                .andExpect(status().isOk());

        mockMvc.perform(delete("/api/chats/" + chatId).header("Authorization", authorization))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/chats/" + chatId + "/messages").header("Authorization", authorization))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/documents/" + documentId).header("Authorization", authorization))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/documents/" + documentId).header("Authorization", authorization))
                .andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/subjects/" + subjectId).header("Authorization", authorization))
                .andExpect(status().isNoContent());
    }

    @AfterEach
    void cleanUp() throws Exception {
        for (User user : testUsers) {
            documentRepository.findAllByOwner_IdOrderByUploadedAtDesc(user.getId())
                    .forEach(document -> {
                        try {
                            documentService.delete(user.getEmail(), document.getId());
                        } catch (Exception exception) {
                            throw new IllegalStateException(exception);
                        }
                    });
            chatRepository.findAllByOwner_IdOrderByUpdatedAtDesc(user.getId())
                    .forEach(chatRepository::delete);
            subjectRepository.findAllByOwner_IdOrderByCreatedAtDesc(user.getId())
                    .forEach(subjectRepository::delete);
            userRepository.delete(user);
        }
    }

    private String login(String email, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"%s"}
                                """.formatted(email, password)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("token").asText();
    }

    private User createUser(String email) {
        User user = new User();
        user.setName("Other User");
        user.setEmail(email);
        user.setPasswordHash(passwordEncoder.encode("test-password-123"));
        return userRepository.saveAndFlush(user);
    }

    private long id(MvcResult result) throws Exception {
        JsonNode response = objectMapper.readTree(result.getResponse().getContentAsString());
        return response.get("id").asLong();
    }
}
