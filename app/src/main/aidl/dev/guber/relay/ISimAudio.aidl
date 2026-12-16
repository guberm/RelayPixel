package dev.guber.relay;
interface ISimAudio {
    String probe() = 1;
    void open(boolean voice) = 2;
    byte[] read(boolean mic) = 3;
    int play(in byte[] pcm) = 4;
    void closeAudio() = 5;
    void destroy() = 16777114;
}
