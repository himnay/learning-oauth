package com.example.oauthapi.config;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class InfoEndpointTest {

    @Autowired
    MockMvc mvc;

    /** The build also records the committer's name, email and host name. Nobody needs a token to read this page. */
    @Test
    void publicInfoShowsTheCommitButNotWhoBuiltIt() throws Exception {
        mvc.perform(get("/actuator/info"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.git.commit.id").exists())
                .andExpect(jsonPath("$.git.commit.user").doesNotExist())
                .andExpect(jsonPath("$.git.build").doesNotExist())
                .andExpect(jsonPath("$.git.remote").doesNotExist());
    }
}
