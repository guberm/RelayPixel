FROM python:3.12-slim
WORKDIR /srv
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY bridge.py translate.py voice.py sample.py ./
USER 10001:10001
CMD ["uvicorn","bridge:app","--host","0.0.0.0","--port","8080","--workers","1","--no-access-log","--ws","websockets","--ws-max-size","65536","--ws-ping-timeout","10"]
