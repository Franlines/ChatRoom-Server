package com.segundaevaluacion.servidor;

import javafx.application.Platform;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.fxml.FXML;
import javafx.scene.control.ListView;
import javafx.scene.control.TextArea;
import javafx.stage.Stage;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class ServidorController {

    //VARIABLES Y CONSTANTES
    private volatile boolean escuchando = true; // Control del bucle de escucha
    private DatagramSocket socketServidor; // Único socket para todas las operaciones
    final private int puertoRecepcion = 5010;
    final private int puertoEnvio = 6010;

    @FXML
    private ListView<String> clientesList;   // Lista de clientes en la interfaz

    @FXML
    private TextArea mensajesArea;    // Área para mostrar mensajes del chat

    private ObservableList<String> clientes = FXCollections.observableArrayList();
    private Map<InetAddress, String> nicks = new ConcurrentHashMap<>();


    public void initialize() {
        clientesList.setItems(clientes);
        new Thread(this::escucharConexiones).start();

        // Configurar el cierre correcto del servidor al cerrar la ventana
        Platform.runLater(() -> {
            Stage stage = (Stage) clientesList.getScene().getWindow();
            stage.setOnCloseRequest(event -> cerrarServidor());
        });
    }

    /**
     * Hilo que se encarga de escuchar conexiones y mensajes de los clientes.
     */
    private void escucharConexiones() {
        try {
            socketServidor = new DatagramSocket(puertoRecepcion);
            byte[] buffer = new byte[2048]; // Tamaño mayor para imágenes

            while (escuchando) {
                DatagramPacket paquete = new DatagramPacket(buffer, buffer.length);
                socketServidor.receive(paquete);

                InetAddress direccionCliente = paquete.getAddress();
                int length = paquete.getLength();
                String mensaje = new String(paquete.getData(), 0, length);

                // Si el mensaje es un encabezado de imagen
                if (mensaje.startsWith("IMAGE:")) {
                    String fileName = mensaje.substring(6);
                    Platform.runLater(() ->
                            mensajesArea.appendText("Se ha recibido una imagen.\n")
                    );
                    receiveImage(fileName, direccionCliente);
                }
                // Manejo de otros mensajes
                else {
                    if (mensaje.startsWith("NICK:")) {
                        String nick = mensaje.substring(5);
                        if (nicks.containsValue(nick)) {
                            String mensajeError = "ERROR:NICK_EN_USO";
                            byte[] bufferError = mensajeError.getBytes();
                            DatagramPacket paqueteError = new DatagramPacket(
                                    bufferError, bufferError.length, direccionCliente, puertoEnvio);
                            socketServidor.send(paqueteError);
                        } else {
                            nicks.put(direccionCliente, nick);
                            Platform.runLater(() -> {
                                clientes.add(nick);
                                mensajesArea.appendText(nick + " se ha unido al chat.\n");
                            });
                            enviarListaClientes();
                        }
                    } else if (mensaje.startsWith("DESCONEXION:")) {
                        String nickDesconectado = mensaje.substring(12);
                        eliminarCliente(direccionCliente, nickDesconectado);
                    } else if (mensaje.equalsIgnoreCase("FIN")) {
                        cerrarServidor();
                        break;
                    } else {
                        String nick = nicks.getOrDefault(direccionCliente, direccionCliente.getHostAddress());
                        Platform.runLater(() -> mensajesArea.appendText(nick + ": " + mensaje + "\n"));
                        reenviarMensaje(nick + ": " + mensaje, direccionCliente);
                    }
                }
            }
        } catch (Exception e) {
            if (!(e instanceof SocketException && e.getMessage().equals("Socket closed"))) {
                e.printStackTrace();
            }
        }
    }

    /**
     * Recibe la imagen enviada por el cliente.
     */
    private void receiveImage(String fileName, InetAddress direccionCliente) {
        try {
            Path downloadDir = Paths.get(System.getProperty("user.home"), "Downloads");
            Files.createDirectories(downloadDir);
            Path filePath = downloadDir.resolve(fileName);

            ByteArrayOutputStream imageData = new ByteArrayOutputStream();
            byte[] buffer = new byte[1024];

            while (true) {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                socketServidor.receive(packet);
                if (packet.getLength() == 0) break;
                imageData.write(packet.getData(), 0, packet.getLength());
            }

            Files.write(filePath, imageData.toByteArray());
            Platform.runLater(() ->
                    mensajesArea.appendText("Imagen recibida y guardada\n")
            );
        } catch (IOException e) {
            Platform.runLater(() ->
                    mensajesArea.appendText("Error al recibir la imagen: " + e.getMessage() + "\n")
            );
        }
    }

    /**
     * Envía la lista actual de clientes a todos los conectados.
     */
    void enviarListaClientes() {
        try {
            String listaClientes = "CLIENTES:" + String.join(",", nicks.values());
            byte[] buffer = listaClientes.getBytes();
            for (InetAddress direccion : nicks.keySet()) {
                DatagramPacket paquete = new DatagramPacket(
                        buffer, buffer.length, direccion, puertoEnvio);
                socketServidor.send(paquete);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /**
     * Reenvía un mensaje a todos los clientes excepto al origen.
     */
    void reenviarMensaje(String mensaje, InetAddress direccionOrigen) {
        try {
            byte[] buffer = mensaje.getBytes();
            for (InetAddress direccion : nicks.keySet()) {
                if (!direccion.equals(direccionOrigen)) {
                    DatagramPacket paquete = new DatagramPacket(
                            buffer, buffer.length, direccion, puertoEnvio);
                    socketServidor.send(paquete);
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /**
     * Elimina un cliente del chat.
     */
    void eliminarCliente(InetAddress direccionCliente, String nick) {
        Platform.runLater(() -> {
            nicks.remove(direccionCliente);
            clientes.remove(nick);
            mensajesArea.appendText(nick + " ha abandonado el chat.\n");
        });
        enviarListaClientes();
    }

    /**
     * Cierra el servidor y notifica a los clientes.
     */
    private void cerrarServidor() {
        escuchando = false;
        if (socketServidor != null && !socketServidor.isClosed()) {
            String mensajeCierre = "SERVIDOR:CERRADO";
            byte[] buffer = mensajeCierre.getBytes();
            for (InetAddress direccion : nicks.keySet()) {
                try {
                    DatagramPacket paquete = new DatagramPacket(
                            buffer, buffer.length, direccion, puertoEnvio);
                    socketServidor.send(paquete);
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
            socketServidor.close();
        }
        Platform.runLater(() -> {
            mensajesArea.appendText("Servidor cerrado.\n");
            Platform.exit();
        });
    }

    public boolean isEscuchando() {
        return escuchando;
    }
}