module com.segundaevaluacion.servidor {
    requires javafx.controls;
    requires javafx.fxml;


    opens com.segundaevaluacion.servidor to javafx.fxml;
    exports com.segundaevaluacion.servidor;
}