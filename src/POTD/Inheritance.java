package POTD;

class Person
{
    private String name;
}

// How can we make the Student class inherit from class Person?
class Student2 extends Person
{
    private int id;
}

public class Inheritance
{
    public static void main(String[] args)
    {
        Student2 s = new Student2();
        System.out.println(s instanceof Student2);
        System.out.println(s instanceof Person);

    }
}
