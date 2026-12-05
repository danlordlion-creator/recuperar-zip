import os
import time
import threading
import zipfile
import zlib

from kivy.app import App
from kivy.clock import Clock
from kivy.uix.boxlayout import BoxLayout
from kivy.uix.button import Button
from kivy.uix.label import Label
from kivy.uix.progressbar import ProgressBar
from kivy.uix.textinput import TextInput


def probar_zip_pin(ruta_zip, carpeta_salida, stop_event, on_progress):
    if not ruta_zip or not os.path.exists(ruta_zip):
        return None, f"[ERROR] No se encontro el archivo: {ruta_zip}"

    os.makedirs(carpeta_salida, exist_ok=True)

    try:
        with zipfile.ZipFile(ruta_zip, "r") as archivo_zip:
            archivos_en_zip = [
                info for info in archivo_zip.infolist() if not info.is_dir()
            ]
            if not archivos_en_zip:
                return None, "[ERROR] El archivo ZIP esta vacio."

            archivo_prueba = archivos_en_zip[0]

            for numero in range(10000):
                if stop_event.is_set():
                    return None, f"[DETENIDO] Proceso cancelado en {numero:04d}."

                pin = f"{numero:04d}"
                pin_bytes = pin.encode("utf-8")

                if numero % 50 == 0 or numero == 9999:
                    on_progress(numero + 1, pin)

                try:
                    with archivo_zip.open(archivo_prueba, pwd=pin_bytes) as f_prueba:
                        f_prueba.read(1)

                    archivo_zip.extractall(path=carpeta_salida, pwd=pin_bytes)
                    ruta_txt = os.path.abspath(
                        os.path.join(carpeta_salida, "contrasena.txt")
                    )
                    with open(ruta_txt, "w", encoding="utf-8") as f:
                        f.write(f"Contrasena: {pin}\n")

                    msg = (
                        f"[OK] Contrasena encontrada: {pin}\n"
                        f"Extraido en: {os.path.abspath(carpeta_salida)}\n"
                        f"Guardado en: {ruta_txt}"
                    )
                    return pin, msg

                except NotImplementedError:
                    return (
                        None,
                        "[ERROR] Este ZIP usa cifrado (como AES) que zipfile estandar de Python no soporta.",
                    )
                except (RuntimeError, zipfile.BadZipFile, zlib.error, OSError, EOFError):
                    continue

    except NotImplementedError:
        return (
            None,
            "[ERROR] Este ZIP usa cifrado (como AES) que zipfile estandar de Python no soporta.",
        )
    except Exception as e:
        return None, f"[ERROR] No se pudo abrir el ZIP: {e}"

    on_progress(10000, "9999")
    return None, "[NO ENCONTRADO] No se hallo una clave numerica de 0000 a 9999."


class RecuperarZipLayout(BoxLayout):
    def __init__(self, **kwargs):
        super().__init__(orientation="vertical", padding=16, spacing=12, **kwargs)

        self.stop_event = threading.Event()
        self.worker_thread = None
        self.start_time = None
        self.timer_ev = None

        self.add_widget(
            Label(
                text="Recuperar ZIP (0000 - 9999)",
                font_size="22sp",
                size_hint_y=None,
                height=44,
            )
        )

        self.add_widget(
            Label(
                text="Ruta del archivo ZIP en el telefono:",
                size_hint_y=None,
                height=28,
                halign="left",
            )
        )

        fila_ruta = BoxLayout(orientation="horizontal", spacing=8, size_hint_y=None, height=48)
        self.txt_ruta = TextInput(
            text="/sdcard/Download/archivo.zip",
            multiline=False,
        )
        btn_descargas = Button(text="Descargas", size_hint_x=0.35)
        btn_descargas.bind(on_press=self.usar_descargas)
        fila_ruta.add_widget(self.txt_ruta)
        fila_ruta.add_widget(btn_descargas)
        self.add_widget(fila_ruta)

        self.lbl_progreso = Label(
            text="Progreso: 0 / 10,000 | PIN: 0000",
            font_size="16sp",
            size_hint_y=None,
            height=32,
        )
        self.add_widget(self.lbl_progreso)

        self.barra = ProgressBar(max=10000, value=0, size_hint_y=None, height=28)
        self.add_widget(self.barra)

        self.lbl_tiempo = Label(
            text="Tiempo transcurrido: 0.0s",
            size_hint_y=None,
            height=28,
        )
        self.add_widget(self.lbl_tiempo)

        fila_botones = BoxLayout(
            orientation="horizontal", spacing=10, size_hint_y=None, height=52
        )
        self.btn_iniciar = Button(text="Iniciar recuperacion")
        self.btn_iniciar.bind(on_press=self.iniciar)

        self.btn_detener = Button(text="Detener", disabled=True)
        self.btn_detener.bind(on_press=self.detener)

        fila_botones.add_widget(self.btn_iniciar)
        fila_botones.add_widget(self.btn_detener)
        self.add_widget(fila_botones)

        self.lbl_resultado = Label(
            text="Esperando inicio...",
            halign="left",
            valign="top",
        )
        self.lbl_resultado.bind(size=self._actualizar_texto)
        self.add_widget(self.lbl_resultado)

    def _actualizar_texto(self, instance, value):
        instance.text_size = (value[0], None)

    def usar_descargas(self, _instance):
        if not self.txt_ruta.text.strip():
            self.txt_ruta.text = "/sdcard/Download/"
        elif not self.txt_ruta.text.startswith("/sdcard/"):
            nombre = os.path.basename(self.txt_ruta.text.strip()) or "archivo.zip"
            self.txt_ruta.text = f"/sdcard/Download/{nombre}"

    def _actualizar_reloj(self, _dt):
        if self.start_time is not None:
            elapsed = time.time() - self.start_time
            self.lbl_tiempo.text = f"Tiempo transcurrido: {elapsed:.1f}s"

    def _reportar_progreso(self, actual, pin):
        Clock.schedule_once(lambda _dt: self._set_progreso_ui(actual, pin), 0)

    def _set_progreso_ui(self, actual, pin):
        self.barra.value = actual
        self.lbl_progreso.text = f"Progreso: {actual} / 10,000 | PIN: {pin}"

    def iniciar(self, _instance):
        if self.worker_thread and self.worker_thread.is_alive():
            return

        ruta_zip = self.txt_ruta.text.strip()
        carpeta_salida = "/sdcard/Download/ZIP_Recuperado"

        self.stop_event.clear()
        self.barra.value = 0
        self.lbl_progreso.text = "Progreso: 0 / 10,000 | PIN: 0000"
        self.lbl_resultado.text = "Probando combinaciones..."
        self.btn_iniciar.disabled = True
        self.btn_detener.disabled = False
        self.start_time = time.time()
        self.lbl_tiempo.text = "Tiempo transcurrido: 0.0s"

        if self.timer_ev:
            self.timer_ev.cancel()
        self.timer_ev = Clock.schedule_interval(self._actualizar_reloj, 0.2)

        def tarea():
            _pin, mensaje = probar_zip_pin(
                ruta_zip, carpeta_salida, self.stop_event, self._reportar_progreso
            )
            Clock.schedule_once(lambda _dt: self._finalizar_ui(mensaje), 0)

        self.worker_thread = threading.Thread(target=tarea, daemon=True)
        self.worker_thread.start()

    def detener(self, _instance):
        self.stop_event.set()
        self.btn_detener.disabled = True
        self.lbl_resultado.text = "Deteniendo..."

    def _finalizar_ui(self, mensaje):
        if self.timer_ev:
            self.timer_ev.cancel()
            self.timer_ev = None
        self._actualizar_reloj(0)
        self.btn_iniciar.disabled = False
        self.btn_detener.disabled = True
        self.lbl_resultado.text = mensaje


class RecuperarZipApp(App):
    def build(self):
        return RecuperarZipLayout()


if __name__ == "__main__":
    RecuperarZipApp().run()
