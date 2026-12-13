<?php

declare(strict_types=1);

namespace VetNutri\Mail;

/**
 * Garde les messages en mémoire (tests, développement local).
 */
final class MemoryMailer implements Mailer
{
    /** @var list<Message> */
    private array $messages = [];

    public function send(Message $message): void
    {
        $this->messages[] = $message;
    }

    /** @return list<Message> */
    public function sent(): array
    {
        return $this->messages;
    }

    public function last(): ?Message
    {
        return $this->messages === [] ? null : $this->messages[array_key_last($this->messages)];
    }

    /** @return list<Message> */
    public function sentTo(string $adresse): array
    {
        return array_values(array_filter($this->messages, static fn (Message $m): bool => $m->to === $adresse));
    }

    public function clear(): void
    {
        $this->messages = [];
    }
}
