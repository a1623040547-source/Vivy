package app.vivy.android;

/** Android may report the container MIME even when an extracted track has no video. */
enum AudioContainer {
  M4A("audio/mp4", "m4a"), WAV("audio/wav", "wav"), MP3("audio/mpeg", "mp3"),
  OGG("audio/ogg", "ogg"), FLAC("audio/flac", "flac");

  final String mime, extension;

  AudioContainer(String mime, String extension) {
    this.mime = mime;
    this.extension = extension;
  }

  static AudioContainer identify(String type, boolean audio, boolean video) {
    if (!audio || video || type == null) return null;
    switch (type) {
      case "video/mp4":
      case "audio/x-m4a": return M4A;
      case "application/ogg": return OGG;
      case "audio/x-wav": return WAV;
      default:
        for (AudioContainer container : values()) if (container.mime.equals(type)) return container;
        return null;
    }
  }
}
