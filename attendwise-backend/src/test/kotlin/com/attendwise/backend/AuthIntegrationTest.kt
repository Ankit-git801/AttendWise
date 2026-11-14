package com.attendwise.backend

import com.attendwise.backend.auth.AuthResponse
import com.attendwise.backend.auth.ChangePasswordRequest
import com.attendwise.backend.auth.LoginRequest
import com.attendwise.backend.auth.RegisterRequest
import com.attendwise.backend.user.UserRepository
import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.MediaType
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@SpringBootTest
@AutoConfigureMockMvc
class AuthIntegrationTest {

    @Autowired
    lateinit var mockMvc: MockMvc

    @Autowired
    lateinit var userRepository: UserRepository

    @Autowired
    lateinit var passwordEncoder: PasswordEncoder

    @Autowired
    lateinit var objectMapper: ObjectMapper

    @BeforeEach
    fun setup() {
        userRepository.deleteAll()
    }

    @Test
    fun `test registration and login flow`() {
        val registerRequest = RegisterRequest(
            email = "test@example.com",
            password = "password123",
            name = "Test User"
        )

        // 1. Register
        val registerResult = mockMvc.post("/api/auth/register") {
            contentType = MediaType.APPLICATION_JSON
            content = objectMapper.writeValueAsString(registerRequest)
        }.andExpect {
            status { isCreated() }
            jsonPath("$.token") { exists() }
            jsonPath("$.user.email") { value("test@example.com") }
        }.andReturn()

        val authResponse = objectMapper.readValue(registerResult.response.contentAsString, AuthResponse::class.java)
        val token = authResponse.token

        // 2. Verify password is hashed in DB
        val savedUser = userRepository.findByEmail("test@example.com").get()
        assertTrue(passwordEncoder.matches("password123", savedUser.passwordHash))

        // 3. Login
        val loginRequest = LoginRequest(
            email = "test@example.com",
            password = "password123"
        )
        mockMvc.post("/api/auth/login") {
            contentType = MediaType.APPLICATION_JSON
            content = objectMapper.writeValueAsString(loginRequest)
        }.andExpect {
            status { isOk() }
            jsonPath("$.token") { exists() }
        }

        // 4. Get Current User (Me)
        mockMvc.get("/api/auth/me") {
            header("Authorization", "Bearer $token")
        }.andExpect {
            status { isOk() }
            jsonPath("$.email") { value("test@example.com") }
            jsonPath("$.name") { value("Test User") }
        }
    }

    @Test
    fun `test unauthorized access rejection`() {
        mockMvc.get("/api/auth/me")
            .andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `test duplicate registration rejection`() {
        val registerRequest = RegisterRequest(
            email = "dup@example.com",
            password = "password123",
            name = "User"
        )
        userRepository.save(com.attendwise.backend.user.User(
            id = "1",
            email = "dup@example.com",
            passwordHash = "hash",
            name = "User"
        ))

        mockMvc.post("/api/auth/register") {
            contentType = MediaType.APPLICATION_JSON
            content = objectMapper.writeValueAsString(registerRequest)
        }.andExpect {
            status { isConflict() }
        }
    }

    @Test
    fun `test invalid login rejection`() {
        mockMvc.post("/api/auth/login") {
            contentType = MediaType.APPLICATION_JSON
            content = objectMapper.writeValueAsString(LoginRequest("no@test.com", "wrong"))
        }.andExpect {
            status { isUnauthorized() }
        }
    }

    @Test
    fun `test password cannot be changed without authentication`() {
        registerAndGetToken("victim@example.com", "password123")

        // The old open endpoint must no longer accept an email + new password from anyone
        mockMvc.post("/api/auth/reset-password") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"victim@example.com","newPassword":"hacked123"}"""
        }.andExpect {
            status { isUnauthorized() }
        }

        mockMvc.post("/api/auth/change-password") {
            contentType = MediaType.APPLICATION_JSON
            content = objectMapper.writeValueAsString(ChangePasswordRequest("password123", "hacked123"))
        }.andExpect {
            status { isUnauthorized() }
        }

        val user = userRepository.findByEmail("victim@example.com").get()
        assertTrue(passwordEncoder.matches("password123", user.passwordHash))
    }

    @Test
    fun `test change password requires the current password`() {
        val token = registerAndGetToken("me@example.com", "password123")

        // Wrong current password is rejected and nothing changes
        mockMvc.post("/api/auth/change-password") {
            header("Authorization", "Bearer $token")
            contentType = MediaType.APPLICATION_JSON
            content = objectMapper.writeValueAsString(ChangePasswordRequest("wrong-password", "newpassword123"))
        }.andExpect {
            status { isBadRequest() }
        }
        assertTrue(passwordEncoder.matches("password123", userRepository.findByEmail("me@example.com").get().passwordHash))

        // Correct current password updates the hash
        mockMvc.post("/api/auth/change-password") {
            header("Authorization", "Bearer $token")
            contentType = MediaType.APPLICATION_JSON
            content = objectMapper.writeValueAsString(ChangePasswordRequest("password123", "newpassword123"))
        }.andExpect {
            status { isOk() }
        }

        mockMvc.post("/api/auth/login") {
            contentType = MediaType.APPLICATION_JSON
            content = objectMapper.writeValueAsString(LoginRequest("me@example.com", "newpassword123"))
        }.andExpect {
            status { isOk() }
        }
    }

    private fun registerAndGetToken(email: String, password: String): String {
        val result = mockMvc.post("/api/auth/register") {
            contentType = MediaType.APPLICATION_JSON
            content = objectMapper.writeValueAsString(RegisterRequest(email, password, "Test User"))
        }.andExpect {
            status { isCreated() }
        }.andReturn()

        return objectMapper.readValue(result.response.contentAsString, AuthResponse::class.java).token
    }
}
