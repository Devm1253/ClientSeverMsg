package org.example.clientsevermsgexample;

import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

final class ChatView {
    private static final int PORT = 6667;
    private static final int MAX_MESSAGE_LENGTH = 20_000;
    private static final InetSocketAddress ADDRESS =
            new InetSocketAddress(InetAddress.getLoopbackAddress(), PORT);

    private final Label status = new Label();
    private final TextArea transcript = new TextArea();
    private final TextField message = new TextField();
    private final Button sendButton = new Button("Send");

    private final ExecutorService sender = Executors.newSingleThreadExecutor(
            Thread.ofVirtual().name("chat-send").factory());
    private volatile boolean closed;
    private volatile ServerSocket listener;
    private volatile Socket connection;

    // Assigned and read only on the JavaFX thread.
    private DataOutputStream output;

    Scene createScene() {
        status.setWrapText(true);
        transcript.setEditable(false);
        transcript.setWrapText(true);

        message.setPromptText("Type a message");
        message.setDisable(true);
        message.setOnAction(event -> send());
        sendButton.setDisable(true);
        sendButton.setOnAction(event -> send());

        HBox input = new HBox(8, message, sendButton);
        HBox.setHgrow(message, Priority.ALWAYS);
        VBox layout = new VBox(10, status, transcript, input);
        layout.setPadding(new Insets(12));
        VBox.setVgrow(transcript, Priority.ALWAYS);
        return new Scene(layout, 460, 350);
    }

    void start(boolean server) {
        status.setText(server ? "Starting chat server…" : "Connecting to User 2…");
        Thread.ofVirtual().name("chat-receive").start(() -> receive(server));
    }

    private void receive(boolean server) {
        try (Socket socket = server ? accept() : new Socket()) {
            connection = socket;
            if (closed) {
                return;
            }
            if (!server) {
                socket.connect(ADDRESS, 3000);
            }

            DataInputStream input = new DataInputStream(socket.getInputStream());
            DataOutputStream stream = new DataOutputStream(socket.getOutputStream());
            update(() -> {
                output = stream;
                message.setDisable(false);
                sendButton.setDisable(false);
                status.setText("Connected to " + (server ? "User 1" : "User 2") + " on localhost");
                message.requestFocus();
            });

            while (!closed) {
                String incoming = input.readUTF();
                update(() -> append(server ? "User 1" : "User 2", incoming));
            }
        } catch (EOFException e) {
            disconnected("Peer disconnected. Reopen both chat windows to reconnect.");
        } catch (IOException e) {
            disconnected("Chat unavailable: " + e.getMessage()
                    + ". Start User 2 first, then reopen User 1.");
        } finally {
            sender.shutdownNow();
        }
    }

    private Socket accept() throws IOException {
        try (ServerSocket serverSocket = new ServerSocket()) {
            listener = serverSocket;
            if (closed) {
                throw new IOException("Chat window closed");
            }
            serverSocket.setReuseAddress(true);
            serverSocket.bind(ADDRESS);
            update(() -> status.setText("Waiting for User 1…"));
            return serverSocket.accept();
        } finally {
            listener = null;
        }
    }

    private void send() {
        String text = message.getText();
        DataOutputStream stream = output;
        if (stream == null || text.isBlank() || sender.isShutdown()) {
            return;
        }
        // writeUTF permits 65,535 bytes, at up to three bytes per UTF-16 code unit.
        if (text.length() > MAX_MESSAGE_LENGTH) {
            status.setText("Use 20,000 characters or fewer per message.");
            return;
        }
        try {
            sender.execute(() -> {
                try {
                    stream.writeUTF(text);
                    stream.flush();
                    update(() -> append("You", text));
                } catch (IOException e) {
                    disconnected("Send failed. Reopen both chat windows to reconnect.");
                    closeSocket(connection);
                }
            });
            message.clear();
        } catch (RejectedExecutionException e) {
            disconnected("Peer disconnected. Reopen both chat windows to reconnect.");
        }
    }

    private void append(String author, String text) {
        transcript.appendText(author + ": " + text + "\n");
    }

    private void disconnected(String reason) {
        update(() -> {
            output = null;
            message.setDisable(true);
            sendButton.setDisable(true);
            status.setText(reason);
        });
    }

    private void update(Runnable action) {
        Platform.runLater(() -> {
            if (!closed) {
                action.run();
            }
        });
    }

    void close() {
        closed = true;
        closeSocket(listener);
        closeSocket(connection);
        sender.shutdownNow();
    }

    private static void closeSocket(Closeable socket) {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // The window is closing or the connection has already failed.
            }
        }
    }
}
