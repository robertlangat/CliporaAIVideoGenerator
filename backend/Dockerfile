FROM python:3.12-slim
RUN apt-get update && apt-get install -y --no-install-recommends ffmpeg fonts-open-sans && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY clipora ./clipora
RUN useradd --create-home clipora && mkdir -p /app/data && chown -R clipora /app/data
USER clipora
EXPOSE 8000
CMD ["uvicorn", "clipora.api:app", "--host", "0.0.0.0", "--port", "8000", "--proxy-headers"]
